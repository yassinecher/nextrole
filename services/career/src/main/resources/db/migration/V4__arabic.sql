-- Standard Arabic (fusha) replaces Tunisian Derja for the onboarding interview (user decision
-- 2026-11-25). The CV it fills stays in French and English.
alter table career.interviews drop constraint if exists interviews_language_check;
update career.interviews set language = 'ar' where language = 'tn';
alter table career.interviews add constraint interviews_language_check check (language in ('fr', 'en', 'ar'));
