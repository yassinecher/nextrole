-- Spoken answers (audio and video modes): the figures of the recording, never the sound itself.
-- metrics: {"seconds", "speechSeconds", "wpm", "pauses", "longestPause", "fillers": {"euh": 2}, "light"}
alter table coach.questions
    add column metrics jsonb,
    add column takes   int not null default 0 check (takes between 0 and 1000);
