-- The onboarding interview can run in Tunisian Derja (Arabic letters): 'tn'. The CV it fills stays
-- in French and English.
alter table career.interviews drop constraint if exists interviews_language_check;
alter table career.interviews add constraint interviews_language_check check (language in ('fr', 'en', 'tn'));
