-- « Retravailler avec l’IA » (2026-12-16): the person's requests on one prepared application and the AI's answers.
alter table career.auto_apply_items
    add column talk jsonb not null default '[]'::jsonb
        check (jsonb_typeof(talk) = 'array' and pg_column_size(talk) < 60000);
