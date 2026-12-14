-- The report of « Candidatures automatiques » (2026-12-14): the facts of each application, for the e-mail of that notification.
-- The app shows the same list from career; these rows only serve the e-mail and go away with the notification.
alter table notify.notifications
    add column details jsonb check (jsonb_typeof(details) = 'array' and pg_column_size(details) < 60000);
