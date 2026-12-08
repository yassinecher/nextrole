import { SpeechLang } from './speech';

/**
 * When does the AI take its turn? From the words, never from the silence alone: people stop in the middle
 * of a sentence to look for a word, and a person who is thinking must not be cut.
 * The figures are milliseconds of silence after the last word.
 */
export const WAIT = {
  /** « Voilà, c’est tout. » */
  said: 1500,
  /** The AI understood a complete answer. */
  done: 2600,
  /** A complete but very short answer (« Oui, deux fois. »), or an odd last word. */
  short: 4000,
  /** A finished sentence, when the AI did not say whether the answer is complete. */
  sentence: 4500,
  /** A finished sentence, but the AI expects more. */
  more: 5500,
  /** An unfinished sentence, or an idea that calls for another one. */
  open: 9000,
  /** Only a few words so far: the person is still looking for their answer. */
  start: 15000,
};

/** « I have finished », at the very end of the answer. */
const CLOSED: Record<SpeechLang, RegExp> = {
  fr: /(?:^|[\s,.])(?:voil[aà]|c['’]est tout|c['’]est bon|j['’]ai (?:fini|termin[eé])|rien d['’]autre|merci(?: beaucoup)?|question suivante|je passe)$/,
  en: /(?:^|[\s,.])(?:that['’]?s (?:it|all)|that is (?:it|all)|i['’]?m done|i am done|i have finished|nothing else|thank you|thanks|next question)$/,
  it: /(?:^|[\s,.])(?:ecco|è tutto|ho finito|nient['’]altro|grazie(?: mille)?|prossima domanda)$/,
  es: /(?:^|[\s,.])(?:eso es todo|es todo|he terminado|nada más|gracias|siguiente pregunta)$/,
  de: /(?:^|[\s,.])(?:das war['’]?s|das ist alles|ich bin fertig|nichts weiter|danke(?: schön)?|nächste frage)$/,
  ar: /(?:^|[\s،.])(?:هذا كل شيء|هذا كل شي|انتهيت|وبس|يكفي|شكرا|شكرًا|هاذاكا هو|هاكا هو|صافي)$/,
};

/** « I do not know »: they may still try, but not for long. */
const UNSURE: Record<SpeechLang, RegExp> = {
  fr: /(?:je (?:ne )?sais pas(?: trop)?|aucune id[eé]e|je (?:ne )?vois pas)$/,
  en: /(?:i (?:do not|don['’]?t) know|no idea)$/,
  it: /(?:non (?:lo )?so|nessuna idea)$/,
  es: /(?:no (?:lo )?sé|ni idea)$/,
  de: /(?:weiß (?:ich )?nicht|keine ahnung)$/,
  ar: /(?:لا أعرف|لا أدري|ما نعرفش|منعرفش)$/,
};

/** « Vous pouvez répéter ? »: a question for the recruiter, not an answer. */
const REPEAT: Record<SpeechLang, RegExp> = {
  fr: new RegExp('(?:pouvez|pourriez|peux|pourrais)(?:[- ](?:vous|tu))? (?:me |la |le )?(?:r[eé]p[eé]ter|reformuler|redire)|^(?:r[eé]p[eé]tez|reformulez|redites)'
    + '|(?:pas|rien) (?:bien )?(?:compris|entendu)(?: (?:la|votre) question)?$|quelle (?:est|[eé]tait) la question'),
  en: new RegExp('(?:can|could) you (?:please )?(?:repeat|rephrase|say (?:it|that) again)|^(?:repeat|say (?:it|that) again)'
    + '|did(?: not|n[\'’]t) (?:understand|hear|catch)(?: (?:it|that|the question|your question))?$|what (?:is|was) the question'),
  it: /(?:può|potrebbe|puoi) (?:ripetere|riformulare)|^ripet|non ho (?:capito|sentito)(?: la domanda)?$|qual (?:è|era) la domanda/,
  es: /(?:puede|podría|puedes) (?:repetir|reformular)|^repit|no (?:he )?(?:entendido|oído)(?: la pregunta)?$|cuál (?:es|era) la pregunta/,
  de: /(?:können|könnten|kannst) sie (?:das )?(?:wiederholen|umformulieren)|^wiederhol|nicht (?:verstanden|gehört)$|was (?:ist|war) die frage/,
  ar: /(?:يمكنك|ممكن) (?:أن )?(?:تعيد|تكرر)|^(?:أعد|كرر|عاود)|(?:لم أفهم|ما فهمتش|لم أسمع|ما سمعتش)(?: السؤال)?$/,
};

/** A last word (or two) that calls for another one. */
const OPEN: Record<SpeechLang, RegExp> = {
  fr: new RegExp('(?:^|[\\s\'’])(?:et|ou|mais|donc|alors|car|que|qu|qui|où|si|comme|quand|puis|ensuite|avec|sans|pour|par|de|d|du|des|la|le|l|les|un|une|à|au|aux|en|dans'
    + '|sur|sous|chez|entre|vers|mon|ma|mes|notre|nos|leurs|ce|cette|ces|son|sa|ses|très|lorsque|puisque|dont|je|j|tu|il|on|euh|heu|hum|ben|bah'
    + '|en fait|du coup|par exemple|c[\'’]est[- ]à[- ]dire|grâce)$'),
  en: new RegExp('(?:^|[\\s\'’])(?:and|or|but|because|with|without|for|of|the|a|an|to|at|from|which|who|where|when|if|like|my|our|their|these|his|its|very|i|we|they'
    + '|um|uh|er|erm|for example|you know|basically)$'),
  it: /(?:^|[\s'’])(?:e|o|ma|perché|quindi|allora|con|senza|per|di|del|della|il|la|lo|le|un|una|a|al|in|che|chi|dove|quando|se|come|mio|nostro|molto|ehm|cioè|tipo|per esempio)$/,
  es: /(?:^|\s)(?:y|o|pero|porque|entonces|con|sin|para|por|de|del|el|la|los|las|un|una|a|al|en|que|quien|donde|cuando|si|como|mi|nuestro|muy|eh|este|o sea|por ejemplo)$/,
  de: /(?:^|\s)(?:und|oder|aber|weil|dass|also|mit|ohne|für|von|der|die|das|den|dem|ein|eine|zu|zum|zur|in|im|wer|wo|wann|wenn|wie|mein|unser|sehr|äh|ähm|zum beispiel)$/,
  ar: /(?:^|\s)(?:و|أو|لكن|لأن|ثم|مع|بدون|من|إلى|في|على|عن|أن|التي|الذي|الذين|إذا|مثل|كان|كانت|هذه|يعني|أمم|أممم|ممم|إيه|أه|باش|خاطر|أما|كيما|مثلا)$/,
};

/** The words alone: small letters, no punctuation at the end. */
const plain = (text: string) => text.trim().toLowerCase().replace(/[\s.!?؟…,،;:»"]+$/u, '');

/** The last word calls for another one (« … parce que »). */
export function unfinished(text: string, lang: SpeechLang): boolean {
  return OPEN[lang].test(plain(text));
}

/** The candidate asks for the question again: short, and nothing else is said. */
export function asksAgain(text: string, lang: SpeechLang): boolean {
  const bare = plain(text);
  return bare.split(/\s+/).length <= 14 && REPEAT[lang].test(bare);
}

/** How long the silence must last before the AI speaks. done: what the AI understood; null when it did not answer. */
export function patience(text: string, lang: SpeechLang, done: boolean | null): number {
  const said = text.trim();
  if (!said) return Infinity;
  const bare = plain(said);
  if (CLOSED[lang].test(bare) || asksAgain(said, lang)) return WAIT.said;
  if (UNSURE[lang].test(bare)) return WAIT.short;
  const open = /(?:\.\.\.|…|,|،|:)$/.test(said) || OPEN[lang].test(bare);
  if (bare.split(/\s+/).length < 8) return done && !open ? WAIT.short : WAIT.start;
  if (open) return done ? WAIT.short : WAIT.open;
  if (done) return WAIT.done;
  return !/[.!?؟]$/.test(said) ? WAIT.open : done === null ? WAIT.sentence : WAIT.more;
}
