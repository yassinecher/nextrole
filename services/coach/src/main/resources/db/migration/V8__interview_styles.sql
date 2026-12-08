-- Phase 4. Two ways to train: « guided » (hints, what the recruiter expects, a feedback after each answer, adapted to the
-- weak points) and « real » (no hint, natural follow-ups, everything in a detailed report at the end). Existing sessions
-- were guided. Interviews also in Italian, Spanish and German, next to fr, en, ar and tn.
alter table coach.sessions add column style text not null default 'guided' check (style in ('guided', 'real'));
alter table coach.sessions drop constraint if exists sessions_language_check;
alter table coach.sessions add constraint sessions_language_check check (language in ('fr', 'en', 'it', 'es', 'de', 'ar', 'tn'));
