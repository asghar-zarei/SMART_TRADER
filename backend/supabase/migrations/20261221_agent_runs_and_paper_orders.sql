-- AI TRADER agent analysis history and explicitly approved paper orders.
-- Access is per-user through Supabase Auth JWT + RLS; no service-role key needed.

create table if not exists public.agent_runs (
  id uuid primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  symbol text not null,
  timeframe text not null,
  created_at timestamptz not null,
  payload jsonb not null
);
create index if not exists agent_runs_user_created_idx
  on public.agent_runs (user_id, created_at desc);

create table if not exists public.paper_orders (
  id uuid primary key,
  run_id uuid not null unique references public.agent_runs(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  symbol text not null,
  side text not null check (side in ('BUY','SELL')),
  quantity numeric(30,12) not null check (quantity > 0),
  entry numeric(30,12) not null check (entry > 0),
  stop_loss numeric(30,12) not null check (stop_loss > 0),
  take_profit numeric(30,12) not null check (take_profit > 0),
  status text not null default 'OPEN_PAPER'
    check (status in ('OPEN_PAPER','CLOSED_PAPER','CANCELLED_PAPER')),
  created_at timestamptz not null
);
create index if not exists paper_orders_user_created_idx
  on public.paper_orders (user_id, created_at desc);

alter table public.agent_runs enable row level security;
alter table public.paper_orders enable row level security;

drop policy if exists "agent runs owner select" on public.agent_runs;
create policy "agent runs owner select" on public.agent_runs
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "agent runs owner insert" on public.agent_runs;
create policy "agent runs owner insert" on public.agent_runs
  for insert to authenticated with check ((select auth.uid()) = user_id);

drop policy if exists "paper orders owner select" on public.paper_orders;
create policy "paper orders owner select" on public.paper_orders
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "paper orders owner insert" on public.paper_orders;
create policy "paper orders owner insert" on public.paper_orders
  for insert to authenticated
  with check (
    (select auth.uid()) = user_id
    and exists (
      select 1 from public.agent_runs r
      where r.id = run_id and r.user_id = (select auth.uid())
    )
  );

-- New tables may not be exposed automatically on current Supabase projects.
revoke all on public.agent_runs from anon, authenticated;
revoke all on public.paper_orders from anon, authenticated;
grant select, insert on public.agent_runs to authenticated;
grant select, insert on public.paper_orders to authenticated;
