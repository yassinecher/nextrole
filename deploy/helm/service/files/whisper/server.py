"""Voice to text for nextrole: faster-whisper "small" on the CPU, next to the ai service.

Listens on 127.0.0.1 only: the ai container of the same pod is the only caller. The audio stays in
memory for the time of one transcription; nothing is written, nothing is logged but the length.

POST /transcribe?lang=fr|en|ar|auto[&live=1][&context=...]   (body: the audio file, webm/ogg/mp4/wav)
     -> {"text", "language", "seconds", "spans", "metrics"}
     live=1: a piece of an answer that is still being said; context: names that may come, then the words just before it.
     spans: when there was a voice, in seconds from the start of the sound.
GET  /health

Speed: Whisper fills every sound up to 30 s with silence, so 2 s of voice cost as much as 30 (5 s on the
staging server). Here only the voice goes through the model, in clips of at most 20 s: 8 s of voice become
text in about 1.5 s, and a long recording never blocks the live pieces of somebody else.
"""
import ctypes
import io
import json
import itertools
import logging
import os
import queue
import re
import threading
import time
import zlib
from concurrent.futures import Future
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

# One heap for every thread, given back after each sound: with one heap per request the process grew
# until Kubernetes killed it in the middle of an answer (1 GB, seen on 2026-12-04).
try:
    libc = ctypes.CDLL("libc.so.6")
    libc.mallopt(-8, 1)  # M_ARENA_MAX
except OSError:
    libc = None

import av
import numpy as np
import onnxruntime
from faster_whisper import WhisperModel
from faster_whisper.tokenizer import Tokenizer
from faster_whisper.transcribe import get_suppressed_tokens, pad_or_trim
from faster_whisper.vad import VadOptions, get_speech_timestamps

onnxruntime.disable_telemetry_events()

MAX_BYTES = 12 * 1024 * 1024
MAX_SECONDS = 240
LANGS = ("fr", "en", "ar")
RATE = 16000
CLIP = 20 * RATE

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s whisper %(message)s")
logging.getLogger("faster_whisper").setLevel(logging.WARNING)
log = logging.getLogger("whisper")

model = None
tokenizers = {}
ready = threading.Event()
# One clip at a time, the CPU is small and shared: the live pieces first, then the recordings.
work = queue.PriorityQueue()
order = itertools.count()

PROMPTS = {
    # The prompt keeps the « euh »: without it Whisper writes them out of the text. Only small words: when the sound is
    # unclear, Whisper may write its prompt again, and a whole sentence (« je vais vous expliquer ») then looks like an answer.
    "fr": "Euh, alors, euh, en fait, du coup.",
    "en": "Um, so, uh, you know.",
    # Tunisian Derja: keeps the hesitations in the text, like « euh » in French.
    "ar": "إيه، يعني، أممم، هاكا.",
}
FILLERS = {
    "fr": ["euh", "heu", "hum", "bah", "en fait", "du coup", "genre"],
    "en": ["um", "uh", "er", "erm", "you know", "basically"],
    "ar": ["يعني", "أمم", "أممم", "ممم", "إيه", "هاكا", "أه"],
}
# What Whisper writes when there is only noise: the ends of the videos it learned from.
# On a short clip, the model sometimes says the same sentence twice.
TWICE = re.compile(r"([^.!?…]{3,}[.!?…])(?:\s+\1)+")
WORD = re.compile(r"[^\W_]+")


def echo(text, lang, hint):
    """Whisper wrote its prompt again (or the words just before), not what was said."""
    said = WORD.findall(text.lower())
    copied = len(said) >= 4 and " ".join(said) in " ".join(WORD.findall(hint.lower()))
    return copied or (len(said) >= 3 and set(said) <= set(WORD.findall(PROMPTS[lang].lower())))


JUNK = re.compile(r"sous-titr|amara\.org|merci d['’]avoir regardé|abonnez-vous|thanks for watching|subscribe to"
                  r"|ترجمة نانسي|اشتركوا في القناة|شكرا على المشاهدة", re.I)


def load():
    global model
    started = time.time()
    model = WhisperModel(os.environ.get("WHISPER_MODEL_DIR", "/models/small"), device="cpu", compute_type="int8",
                         cpu_threads=int(os.environ.get("WHISPER_THREADS", "2")), num_workers=1)
    for lang in LANGS:
        tokenizers[lang] = Tokenizer(model.hf_tokenizer, True, task="transcribe", language=lang)
    # The first answer of the day does not wait for the voice detector to start.
    voice(np.zeros(RATE, np.float32))
    hear(np.zeros(RATE, np.float32), "fr", "", True)
    ready.set()
    log.info("model ready in %.1fs", time.time() - started)
    while True:
        _, _, future, args = work.get()
        try:
            future.set_result(hear(*args))
        except Exception as e:
            future.set_exception(e)


def submit(live, *args):
    future = Future()
    work.put((0 if live else 1, next(order), future, args))
    return future


def decode(data):
    """The first audio track (webm, ogg, mp4, wav), as 16 kHz mono floats, in memory only."""
    resampler = av.audio.resampler.AudioResampler(format="s16", layout="mono", rate=RATE)
    raw = io.BytesIO()
    with av.open(io.BytesIO(data), mode="r") as container:
        for frame in container.decode(audio=0):
            for out in resampler.resample(frame):
                raw.write(out.to_ndarray().tobytes())
        for out in resampler.resample(None):
            raw.write(out.to_ndarray().tobytes())
    return np.frombuffer(raw.getbuffer(), dtype=np.int16).astype(np.float32) / 32768.0


def voice(audio):
    """When somebody speaks: [(start, end)] in samples."""
    options = VadOptions(threshold=0.4, min_speech_duration_ms=120, max_speech_duration_s=18,
                         min_silence_duration_ms=350, speech_pad_ms=0)
    return [(s["start"], s["end"]) for s in get_speech_timestamps(audio, options)]


def clips(audio, spans):
    """The voice only, in clips of at most 20 s, with 0.2 s around each span."""
    edge = RATE // 5
    out, parts, length, last = [], [], 0, 0
    for start, end in spans:
        part = audio[max(last, start - edge):min(len(audio), end + edge)]
        last = min(len(audio), end + edge)
        if parts and length + len(part) > CLIP:
            out.append(np.concatenate(parts))
            parts, length = [], 0
        parts.append(part)
        length += len(part)
    if parts:
        out.append(np.concatenate(parts))
    return out


def hear(clip, lang, context, live):
    """(text, language, sure) of one clip. Only the sound there is goes through the encoder."""
    frames = min(3000, len(clip) // 160 + 60)
    encoded = model.encode(pad_or_trim(model.feature_extractor(clip), frames))
    if lang is None:
        found = {token.strip("<|>"): p for token, p in model.model.detect_language(encoded)[0]}
        lang = max(LANGS, key=lambda code: found.get(code, 0))
    tokenizer = tokenizers[lang]

    def words(hint, beam):
        """(goes round in circles, doubt, text), the best one first when sorted; and how sure it is that nobody speaks."""
        prompt = model.get_prompt(tokenizer, tokenizer.encode(" " + hint.strip()), without_timestamps=True)
        result = model.model.generate(encoded, [prompt], beam_size=beam, suppress_blank=True,
                                      max_length=min(448, len(prompt) + len(clip) * 12 // RATE + 24),
                                      suppress_tokens=list(get_suppressed_tokens(tokenizer, [-1])),
                                      return_scores=True, return_no_speech_prob=True)[0]
        text = TWICE.sub(r"\1", tokenizer.decode([t for t in result.sequences_ids[0] if t < tokenizer.eot]).strip())
        raw = text.encode("utf-8")
        circles = bool(raw) and len(raw) / len(zlib.compress(raw)) > 2.4
        return (circles, -(result.scores[0] if result.scores else 0), text), result.no_speech_prob

    hint = PROMPTS[lang] + " " + context[-360:]
    best, silence = words(hint, 1 if live else 2)
    if silence > 0.6 and best[1] > 1.0:
        return "", lang, False
    if best[2] and (best[0] or best[1] > 1.2):
        # The words before may have misled the model: once more without them (0.5 s).
        best = min(best, words(PROMPTS[lang], 2)[0])
        if not live and (best[0] or best[1] > 1.2):
            # A recording can wait for the slow and careful way (5 s or more), somebody on the phone cannot.
            segments, _ = model.transcribe(clip, language=lang, beam_size=2, temperature=[0.0, 0.4], without_timestamps=True,
                                           condition_on_previous_text=False, initial_prompt=PROMPTS[lang])
            best = (False, 0, " ".join(x.text.strip() for x in segments).strip())
    text = "" if best[0] or echo(best[2], lang, hint) else best[2]
    return ("" if JUNK.search(text) and len(text) < 90 else text), lang, bool(text) and best[1] <= 0.8


def transcribe(audio, lang, context, live):
    spans = voice(audio)
    texts = []
    for clip in clips(audio, spans):
        text, lang, sure = submit(live, clip, lang, context, live).result()
        if text:
            texts.append(text)
        # Doubtful words would mislead the next clip.
        if sure:
            context = text
    return " ".join(texts), lang or "fr", [(a / RATE, b / RATE) for a, b in spans] if texts else []


class Handler(BaseHTTPRequestHandler):
    server_version = "nextrole-whisper"

    def log_message(self, fmt, *args):  # no access log: the query has nothing useful
        pass

    def reply(self, status, body):
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path == "/health":
            self.reply(200, {"ready": ready.is_set()})
        else:
            self.reply(404, {"error": "not_found"})

    def do_POST(self):
        url = urlparse(self.path)
        if url.path != "/transcribe":
            self.reply(404, {"error": "not_found"})
            return
        if not ready.is_set():
            self.reply(503, {"error": "not_ready"})
            return
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0:
            self.reply(400, {"error": "no_audio"})
            return
        if length > MAX_BYTES:
            self.reply(413, {"error": "too_big"})
            return
        data = self.rfile.read(length)
        query = parse_qs(url.query)
        lang = (query.get("lang") or ["auto"])[0]
        started = time.time()
        try:
            audio = decode(data)
            seconds = len(audio) / RATE
            if seconds > MAX_SECONDS:
                self.reply(413, {"error": "too_long"})
                return
            text, lang, spans = transcribe(audio, lang if lang in LANGS else None, (query.get("context") or [""])[0],
                                           "live" in query)
        except Exception as e:  # unreadable audio
            log.info("audio not read: %s", type(e).__name__)
            self.reply(400, {"error": "unreadable_audio"})
            return
        finally:
            if libc:
                libc.malloc_trim(0)
        log.info("%.0fs of audio in %.1fs%s", seconds, time.time() - started, " (live)" if "live" in query else "")
        self.reply(200, {"text": text, "language": lang, "seconds": round(seconds, 1),
                         "spans": [[round(a, 2), round(b, 2)] for a, b in spans],
                         "metrics": metrics(text, spans, seconds, lang)})


def metrics(text, spans, seconds, language):
    """Words and silences only: length, speech time, words per minute, long silences, filler words."""
    out = {"seconds": round(seconds, 1)}
    words = len(text.split())
    if words and spans:
        gaps = [max(0.0, b[0] - a[1]) for a, b in zip(spans, spans[1:])]
        speech = max(0.1, (spans[-1][1] - spans[0][0]) - sum(g for g in gaps if g >= 1.0))
        long_gaps = [g for g in gaps if g >= 3.0]
        out.update({"speechSeconds": round(speech, 1), "wpm": round(words / speech * 60),
                    "pauses": len(long_gaps), "longestPause": round(max(long_gaps), 1) if long_gaps else 0})
    lower = text.lower()
    found = {}
    for f in FILLERS.get(language, FILLERS["fr"]):
        n = len(re.findall(r"(?<![\w'’])" + re.escape(f) + r"(?![\w'’])", lower))
        if n:
            found[f] = n
    out["fillers"] = found
    return out


if __name__ == "__main__":
    threading.Thread(target=load, daemon=True).start()
    ThreadingHTTPServer((os.environ.get("WHISPER_HOST", "127.0.0.1"), int(os.environ.get("WHISPER_PORT", "9000"))), Handler).serve_forever()
