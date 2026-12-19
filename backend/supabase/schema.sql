-- SMART TRADER initial multi-user data model for Supabase Postgres.
-- Apply in Supabase SQL Editor only after creating a project.
-- Broker secrets/passwords are deliberately NOT stored in these tables.

create table if not exists public.user_profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text,
  created_at timestamptz not null default now()
);

create table if not exists public.broker_accounts (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  broker_code text not null,
  platform text not null check (platform in ('MT4','MT5')),
  environment text not null default 'demo' check (environment in ('demo','live')),
  external_account_ref text,
  connection_status text not null default 'pending'
    check (connection_status in ('pending','connected','disconnected','error','unsupported')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.cashier_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  broker_account_id uuid not null references public.broker_accounts(id) on delete cascade,
  event_type text not null check (event_type in ('deposit','withdrawal')),
  amount numeric(20,8) not null check (amount > 0),
  currency text not null,
  status text not null default 'pending'
    check (status in ('pending','confirmed','failed','cancelled')),
  external_reference text,
  created_at timestamptz not null default now()
);

alter table public.user_profiles enable row level security;
alter table public.broker_accounts enable row level security;
alter table public.cashier_events enable row level security;

drop policy if exists "profile owner read" on public.user_profiles;
create policy "profile owner read" on public.user_profiles
  for select to authenticated using (auth.uid() = id);
drop policy if exists "profile owner insert" on public.user_profiles;
create policy "profile owner insert" on public.user_profiles
  for insert to authenticated with check (auth.uid() = id);
drop policy if exists "profile owner update" on public.user_profiles;
create policy "profile owner update" on public.user_profiles
  for update to authenticated using (auth.uid() = id) with check (auth.uid() = id);

drop policy if exists "broker accounts owner all" on public.broker_accounts;
create policy "broker accounts owner all" on public.broker_accounts
  for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

drop policy if exists "cashier events owner read" on public.cashier_events;
create policy "cashier events owner read" on public.cashier_events
  for select to authenticated using (auth.uid() = user_id);

-- Do not grant clients permission to write cashier_events. Only a trusted,
-- authenticated broker webhook / server-side service role may record confirmed
-- deposits or withdrawals. Never expose the service_role key in the Android app.
revoke insert, update, delete on public.cashier_events from anon, authenticated;


create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.user_profiles (id, display_name)
  values (new.id, coalesce(new.raw_user_meta_data ->> 'display_name', ''));
  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute procedure public.handle_new_user();
