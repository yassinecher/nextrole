-- When a web search about this company was last made: the searches are counted, so it is not made again for two months, and the
-- companies read before the search was turned on get theirs.
alter table career.company_sites add column web_at timestamptz;
