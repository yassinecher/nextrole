-- Token budgets (2026-12-07), the copy of account's payments.plans (V9): one budget per day and per week, in AI tokens
-- (tokens_in + tokens_out of ai.usage) plus the seconds of voice × voice_tokens_per_second. The counts per feature stay
-- as optional caps, empty by default.
alter table ai.plan_limits
    add column tokens_day  int check (tokens_day >= 0),
    add column tokens_week int check (tokens_week >= 0);

update ai.plan_limits set tokens_day = case code when 'free' then 100000 when 'pro' then 400000 when 'premium' then 1000000 end,
                          tokens_week = case code when 'free' then 300000 when 'pro' then 1200000 when 'premium' then 3000000 end,
                          chat_per_day = null, voice_minutes_day = null, voice_minutes_week = null, voice_minutes_month = null,
                          cv_analyses_month = null, cv_generations_month = null, matches_per_day = null, updated_at = now()
where code in ('free', 'pro', 'premium');

-- Gemini Live gives no token count to the server: a second of call counts as this many tokens (audio in and out).
alter table ai.settings add column voice_tokens_per_second int not null default 32 check (voice_tokens_per_second between 1 and 1000);
