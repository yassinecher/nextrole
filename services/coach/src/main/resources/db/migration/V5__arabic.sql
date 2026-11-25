-- Standard Arabic (fusha) replaces Tunisian Derja as the Arabic language: the AI's voices read
-- fusha well and Derja badly (user decision 2026-11-25). The candidate may still answer in Derja.
alter table coach.sessions drop constraint if exists sessions_language_check;
alter table coach.exercises drop constraint if exists exercises_language_check;
update coach.sessions set language = 'ar' where language = 'tn';
update coach.exercises set language = 'ar' where language = 'tn';
alter table coach.sessions add constraint sessions_language_check check (language in ('fr', 'en', 'ar'));
alter table coach.exercises add constraint exercises_language_check check (language in ('fr', 'en', 'ar'));
