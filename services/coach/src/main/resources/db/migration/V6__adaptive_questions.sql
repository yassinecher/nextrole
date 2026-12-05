-- Lot E: the questions of a practice session are written one by one, from the candidate's context,
-- their earlier answers and their weak points. A session knows how many questions it will have
-- (planned); the next one is added while the candidate answers the current one.
-- 'situational' (a « mise en situation »: what would you do if…) joins the kinds of question.

alter table coach.sessions add column planned int check (planned between 1 and 12);
update coach.sessions s set planned = greatest(1, (select count(*) from coach.questions q where q.session_id = s.id))
where planned is null;
alter table coach.sessions alter column planned set not null;
-- The kinds of the questions, in order (« behavioral,technical,situational… »), chosen when the session starts.
alter table coach.sessions add column plan text check (length(plan) <= 400);

alter table coach.questions drop constraint if exists questions_kind_check;
alter table coach.questions add constraint questions_kind_check
    check (kind in ('intro', 'motivation', 'behavioral', 'situational', 'strength', 'weakness', 'technical', 'project'));
alter table coach.bank drop constraint if exists bank_kind_check;
alter table coach.bank add constraint bank_kind_check
    check (kind in ('intro', 'motivation', 'behavioral', 'situational', 'strength', 'weakness', 'technical', 'project'));

-- The same question never twice in one session: earlier copies without an answer go, the others are told apart.
delete from coach.questions q using coach.questions p
where q.session_id = p.session_id and lower(q.text) = lower(p.text) and q.position > p.position and q.answer is null;
update coach.questions q set text = left(q.text, 590) || ' (' || q.position || ')'
where exists (select 1 from coach.questions p
              where p.session_id = q.session_id and lower(p.text) = lower(q.text) and p.position < q.position);
create unique index questions_session_text_idx on coach.questions (session_id, lower(text));
