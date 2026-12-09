-- 믿는다, 내일의 나 — Supabase 설정
-- Supabase 대시보드 > SQL Editor에 통째로 붙여넣고 Run을 누른다. 여러 번 실행해도 된다.
-- 모든 시간 판정은 DB 서버 시각(now())으로 한다. 기기 시계를 바꿔도 소용없다.

-- 1. 하루 일정: 사용자당 날짜 하나에 한 행
create table if not exists public.days (
  user_id    uuid not null default auth.uid() references auth.users(id) on delete cascade,
  date       date not null,
  schedule   text not null check (length(schedule) < 20000),
  updated_at timestamptz not null default now(),
  primary key (user_id, date)
);

-- 2. 비상탈출: 사용자당 한 달에 한 행 (앱은 읽기만, 사용은 아래 use_escape 함수로만)
create table if not exists public.escapes (
  user_id  uuid not null references auth.users(id) on delete cascade,
  month    text not null check (month ~ '^\d{4}-\d{2}$'),
  used     int  not null default 0 check (used between 0 and 2),
  date     date,
  block_id text,
  primary key (user_id, month)
);

-- 3. 응원 문장: 사용자당 한 행
create table if not exists public.settings (
  user_id    uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  sentences  text[] not null check (cardinality(sentences) between 3 and 30),
  updated_at timestamptz not null default now()
);

-- D일 일정의 봉인 시각 = 전날 23:00 (한국 시간)
create or replace function public.seal_time(d date) returns timestamptz
language sql stable set search_path = '' as $$
  select (d::timestamp - interval '1 hour') at time zone 'Asia/Seoul'
$$;

-- 행 단위 보안: 각 행은 주인만
alter table public.days     enable row level security;
alter table public.escapes  enable row level security;
alter table public.settings enable row level security;

drop policy if exists days_select on public.days;
drop policy if exists days_insert on public.days;
drop policy if exists days_update on public.days;
drop policy if exists days_delete on public.days;
create policy days_select on public.days for select to authenticated
  using (user_id = (select auth.uid()));
create policy days_insert on public.days for insert to authenticated
  with check (user_id = (select auth.uid()) and now() < public.seal_time(date));
create policy days_update on public.days for update to authenticated
  using (user_id = (select auth.uid()) and now() < public.seal_time(date))
  with check (user_id = (select auth.uid()) and now() < public.seal_time(date));
create policy days_delete on public.days for delete to authenticated
  using (user_id = (select auth.uid()) and now() < public.seal_time(date));

drop policy if exists escapes_select on public.escapes;
create policy escapes_select on public.escapes for select to authenticated
  using (user_id = (select auth.uid()));

drop policy if exists settings_select on public.settings;
drop policy if exists settings_insert on public.settings;
drop policy if exists settings_update on public.settings;
create policy settings_select on public.settings for select to authenticated
  using (user_id = (select auth.uid()));
create policy settings_insert on public.settings for insert to authenticated
  with check (user_id = (select auth.uid()));
create policy settings_update on public.settings for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

-- 비상탈출 사용: 이번 달 2회까지, 한 번에 1씩만. 남은 횟수를 돌려준다.
create or replace function public.use_escape(p_block_id text) returns int
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
  local_now timestamp := now() at time zone 'Asia/Seoul';
  m text := to_char(local_now, 'YYYY-MM');
  n int;
begin
  if uid is null then raise exception 'NOT_SIGNED_IN'; end if;
  if p_block_id is null or length(p_block_id) = 0 or length(p_block_id) > 64 then raise exception 'BAD_BLOCK'; end if;
  insert into public.escapes (user_id, month) values (uid, m) on conflict do nothing;
  select used into n from public.escapes where user_id = uid and month = m for update;
  if n >= 2 then raise exception 'NO_ESCAPES_LEFT'; end if;
  update public.escapes set used = n + 1, date = local_now::date, block_id = p_block_id
    where user_id = uid and month = m;
  return 2 - (n + 1);
end
$$;

-- 권한: 로그인한 사용자에게 필요한 만큼만. 로그인 안 한 요청(anon)은 아무것도 못 한다.
revoke all on public.days, public.escapes, public.settings from anon, authenticated;
grant usage on schema public to authenticated;
grant select, insert, update, delete on public.days to authenticated;
grant select on public.escapes to authenticated;
grant select, insert, update on public.settings to authenticated;
revoke all on function public.use_escape(text) from public, anon;
grant execute on function public.use_escape(text) to authenticated;
grant execute on function public.seal_time(date) to authenticated;
