-- Tunisian Derja ('tn', in Arabic letters) comes back next to standard Arabic ('ar'): the candidate chooses which Arabic
-- the interview is in (user decision 2026-12-05). Gemini's voice speaks Derja well; nextrole's own voice, which reads it
-- less well, is only the fallback. Coaches' exercises stay in fr, en or ar.
alter table coach.sessions drop constraint if exists sessions_language_check;
alter table coach.sessions add constraint sessions_language_check check (language in ('fr', 'en', 'ar', 'tn'));
