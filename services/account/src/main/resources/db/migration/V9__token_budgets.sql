-- Token budgets (2026-12-07): the candidate sees one meter, the share of the day's and the week's budget used, as
-- Claude shows it; no count per feature. The budget is in AI tokens (what the models read and write); a second of voice
-- counts as ai.settings.voice_tokens_per_second tokens. The counts per feature stay as optional caps for the admin,
-- empty by default; the completed interviews per month and the length of one call stay.
alter table payments.plans
    add column tokens_day  int check (tokens_day >= 0),
    add column tokens_week int check (tokens_week >= 0);

update payments.plans set tokens_day = case code when 'free' then 100000 when 'pro' then 400000 when 'premium' then 1000000 end,
                          tokens_week = case code when 'free' then 300000 when 'pro' then 1200000 when 'premium' then 3000000 end,
                          chat_per_day = null, voice_minutes_day = null, voice_minutes_week = null, voice_minutes_month = null,
                          cv_analyses_month = null, cv_generations_month = null, matches_per_day = null, updated_at = now()
where code in ('free', 'pro', 'premium');
