"""Voice to text for nextrole: faster-whisper "small" on the CPU, next to the ai service.

Listens on 127.0.0.1 only: the ai container of the same pod is the only caller. The audio stays in
memory for the time of one transcription; nothing is written, nothing is logged but the length.
POST /transcribe?lang=fr|en|ar|auto  (body: the audio file, webm/ogg/mp4/wav)  ->  {"text", "language", "seconds"}
GET  /health
"""
import io
import json
import logging
import os
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import av
import numpy as np
from faster_whisper import WhisperModel

MAX_BYTES = 12 * 1024 * 1024
MAX_SECONDS = 240
LANGS = {"fr", "en", "ar"}

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s whisper %(message)s")
log = logging.getLogger("whisper")

model = None
ready = threading.Event()
# One transcription at a time: the CPU is small and shared.
busy = threading.Lock()


def load():
    global model
    started = time.time()
    model = WhisperModel(os.environ.get("WHISPER_MODEL_DIR", "/models/small"), device="cpu", compute_type="int8",
                         cpu_threads=int(os.environ.get("WHISPER_THREADS", "2")), num_workers=1)
    ready.set()
    log.info("model ready in %.1fs", time.time() - started)


def decode(data):
    """The first audio track (webm, ogg, mp4, wav), as 16 kHz mono floats, in memory only."""
    resampler = av.audio.resampler.AudioResampler(format="s16", layout="mono", rate=16000)
    raw = io.BytesIO()
    with av.open(io.BytesIO(data), mode="r") as container:
        for frame in container.decode(audio=0):
            for out in resampler.resample(frame):
                raw.write(out.to_ndarray().tobytes())
        for out in resampler.resample(None):
            raw.write(out.to_ndarray().tobytes())
    return np.frombuffer(raw.getbuffer(), dtype=np.int16).astype(np.float32) / 32768.0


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
        audio = self.rfile.read(length)
        lang = (parse_qs(url.query).get("lang") or ["auto"])[0]
        lang = lang if lang in LANGS else None
        started = time.time()
        with busy:
            try:
                # The prompt keeps the « euh »: without it Whisper writes them out of the text
                segments, info = model.transcribe(decode(audio), language=lang, beam_size=2, vad_filter=True,
                                                  condition_on_previous_text=False, word_timestamps=True,
                                                  initial_prompt=PROMPTS.get(lang or "", PROMPTS["fr"]))
                if info.duration > MAX_SECONDS:
                    self.reply(413, {"error": "too_long"})
                    return
                segments = list(segments)
                text = " ".join(s.text.strip() for s in segments).strip()
                words = [w for s in segments for w in (s.words or [])]
            except Exception as e:  # unreadable audio
                log.info("audio not read: %s", type(e).__name__)
                self.reply(400, {"error": "unreadable_audio"})
                return
        log.info("%.0fs of audio in %.1fs", info.duration, time.time() - started)
        self.reply(200, {"text": text, "language": info.language, "seconds": round(info.duration, 1),
                         "metrics": metrics(text, words, info.duration, info.language)})


PROMPTS = {
    "fr": "Euh, alors, en fait, euh, je vais vous expliquer, du coup.",
    "en": "Um, so, uh, you know, I will explain.",
    # Tunisian Derja: keeps the hesitations in the text, like « euh » in French.
    "ar": "إيه، يعني، أممم، هاكا، باش نحكيلك.",
}
FILLERS = {
    "fr": ["euh", "heu", "hum", "bah", "en fait", "du coup", "genre"],
    "en": ["um", "uh", "er", "erm", "you know", "basically"],
    "ar": ["يعني", "أمم", "أممم", "ممم", "إيه", "هاكا", "أه"],
}


def metrics(text, words, duration, language):
    """Words and silences only: length, speech time, words per minute, long silences, filler words."""
    out = {"seconds": round(duration, 1)}
    if words:
        gaps = [max(0.0, b.start - a.end) for a, b in zip(words, words[1:])]
        speech = max(0.1, (words[-1].end - words[0].start) - sum(g for g in gaps if g >= 1.0))
        long_gaps = [g for g in gaps if g >= 3.0]
        out.update({"speechSeconds": round(speech, 1), "wpm": round(len(words) / speech * 60),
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
