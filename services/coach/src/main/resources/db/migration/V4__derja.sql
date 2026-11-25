-- Tunisian Derja (in Arabic letters) as a third language of the Salle d'entraînement and of the
-- coaches' exercises: 'tn'.
alter table coach.sessions drop constraint if exists sessions_language_check;
alter table coach.sessions add constraint sessions_language_check check (language in ('fr', 'en', 'tn'));
alter table coach.exercises drop constraint if exists exercises_language_check;
alter table coach.exercises add constraint exercises_language_check check (language in ('fr', 'en', 'tn'));
