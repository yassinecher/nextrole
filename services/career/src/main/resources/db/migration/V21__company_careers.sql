-- A company's own careers site (careers.dxc.com, its Workday or Lever page): applications to it go there, never by mail.
alter table career.company_sites
    add column careers   text check (length(careers) <= 400),
    add column offers_at timestamptz;
