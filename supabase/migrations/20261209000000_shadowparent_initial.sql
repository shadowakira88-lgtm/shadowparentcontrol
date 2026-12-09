-- Shadow Parent Control: schema, row level security and RPC functions.
-- Everything is prefixed with sp_ so it can live next to other things in the same Supabase project.
-- Run this once in the Supabase SQL editor (or apply it as a migration).

create extension if not exists pgcrypto with schema extensions;

-- ------------------------------------------------------------------ tables

create table if not exists public.sp_families (
  id uuid primary key default gen_random_uuid(),
  name text not null default '',
  star_min int not null default 60,
  gem_min int not null default 1440,
  daily_cap int not null default 3,
  pin_salt text not null default '',
  pin_hash text not null default '',
  presets jsonb not null default '[]'::jsonb,
  created_at timestamptz not null default now()
);

create table if not exists public.sp_members (
  family_id uuid not null references public.sp_families(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  primary key (family_id, user_id)
);
create index if not exists sp_members_user_idx on public.sp_members(user_id);

create table if not exists public.sp_children (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.sp_families(id) on delete cascade,
  name text not null default '',
  emoji text not null default '🙂',
  device_token_hash text,
  paired boolean generated always as (device_token_hash is not null) stored,
  device_name text not null default '',
  last_seen timestamptz,
  stars bigint not null default 0 check (stars >= 0),
  gems bigint not null default 0 check (gems >= 0),
  command text not null default 'AUTO' check (command in ('AUTO','LOCKED','UNLOCKED')),
  unlock_until bigint not null default 0,
  schedules jsonb not null default '[]'::jsonb,
  allowed_apps jsonb not null default '[]'::jsonb,
  installed_apps jsonb not null default '[]'::jsonb,
  earn_day text not null default '',
  earn_today bigint not null default 0,
  protection boolean not null default false,
  app_version text not null default '',
  pair_code text,
  pair_expires bigint not null default 0,
  created_at timestamptz not null default now()
);
create index if not exists sp_children_family_idx on public.sp_children(family_id);
create unique index if not exists sp_children_pair_code_key on public.sp_children(pair_code) where pair_code is not null;

create table if not exists public.sp_ledger (
  id uuid primary key default gen_random_uuid(),
  child_id uuid not null references public.sp_children(id) on delete cascade,
  kind text not null,
  currency text not null,
  amount bigint not null,
  note text not null default '',
  source text not null default '',
  op_id uuid,
  at timestamptz not null default now()
);
create index if not exists sp_ledger_child_idx on public.sp_ledger(child_id, at desc);
create unique index if not exists sp_ledger_op_key on public.sp_ledger(child_id, op_id) where op_id is not null;

create table if not exists public.sp_claim_fails (
  at timestamptz not null default now()
);

-- ------------------------------------------------------------------ helpers

create or replace function public.sp_server_ms() returns bigint
language sql as $$ select (extract(epoch from clock_timestamp()) * 1000)::bigint $$;

create or replace function public.sp_is_member(fid uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.sp_members m where m.family_id = fid and m.user_id = (select auth.uid()))
$$;

-- State of one child as the kid phone sees it (includes the family rates and PIN hash it needs).
create or replace function public.sp_kid_state(p_child uuid) returns jsonb
language sql security definer set search_path = public, extensions as $$
  select jsonb_build_object(
    'id', c.id, 'family_id', c.family_id, 'name', c.name, 'emoji', c.emoji,
    'paired', true, 'device_name', c.device_name,
    'last_seen_ms', (extract(epoch from c.last_seen) * 1000)::bigint,
    'stars', c.stars, 'gems', c.gems,
    'command', c.command, 'unlock_until', c.unlock_until,
    'schedules', c.schedules, 'allowed_apps', c.allowed_apps,
    'earn_day', c.earn_day, 'earn_today', c.earn_today,
    'protection', c.protection, 'app_version', c.app_version,
    'star_min', f.star_min, 'gem_min', f.gem_min, 'daily_cap', f.daily_cap,
    'pin_salt', f.pin_salt, 'pin_hash', f.pin_hash,
    'server_ms', public.sp_server_ms())
  from public.sp_children c join public.sp_families f on f.id = c.family_id
  where c.id = p_child
$$;

-- ------------------------------------------------------------------ parent functions (signed in)

create or replace function public.sp_create_family(p_name text, p_pin_salt text, p_pin_hash text, p_presets jsonb)
returns uuid language plpgsql security definer set search_path = public, extensions as $$
declare v_uid uuid := auth.uid(); v_id uuid;
begin
  if v_uid is null then raise exception 'not_authenticated'; end if;
  insert into public.sp_families(name, pin_salt, pin_hash, presets)
  values (left(coalesce(p_name, ''), 80), coalesce(p_pin_salt, ''), coalesce(p_pin_hash, ''), coalesce(p_presets, '[]'::jsonb))
  returning id into v_id;
  insert into public.sp_members(family_id, user_id) values (v_id, v_uid);
  return v_id;
end $$;

create or replace function public.sp_create_pair_code(p_child uuid) returns text
language plpgsql security definer set search_path = public, extensions as $$
declare
  c public.sp_children; code text; b bytea; n int := 0;
  now_ms bigint := public.sp_server_ms();
begin
  select * into c from public.sp_children where id = p_child;
  if not found or not public.sp_is_member(c.family_id) then raise exception 'forbidden'; end if;
  update public.sp_children set pair_code = null, pair_expires = 0
   where pair_code is not null and pair_expires < now_ms;
  loop
    b := gen_random_bytes(3);
    code := lpad(((((get_byte(b, 0) * 65536) + (get_byte(b, 1) * 256) + get_byte(b, 2)) % 900000) + 100000)::text, 6, '0');
    exit when not exists (select 1 from public.sp_children where pair_code = code);
    n := n + 1;
    if n > 30 then raise exception 'no_code'; end if;
  end loop;
  -- a new code always resets the old device link
  update public.sp_children
     set pair_code = code, pair_expires = now_ms + 600000,
         device_token_hash = null, device_name = '', protection = false
   where id = p_child;
  return code;
end $$;

-- Parent gives (delta > 0) or fines (delta < 0). A fine never takes the balance below 0.
create or replace function public.sp_adjust_points(p_child uuid, p_currency text, p_delta bigint, p_note text)
returns void language plpgsql security definer set search_path = public, extensions as $$
declare c public.sp_children; cur text; bal bigint; d bigint;
begin
  select * into c from public.sp_children where id = p_child for update;
  if not found or not public.sp_is_member(c.family_id) then raise exception 'forbidden'; end if;
  cur := case when p_currency = 'GEM' then 'GEM' else 'STAR' end;
  bal := case when cur = 'GEM' then c.gems else c.stars end;
  d := case when p_delta < 0 then -least(-p_delta, bal) else least(p_delta, 100000) end;
  if d = 0 then return; end if;
  if cur = 'GEM' then
    update public.sp_children set gems = gems + d where id = c.id;
  else
    update public.sp_children set stars = stars + d where id = c.id;
  end if;
  insert into public.sp_ledger(child_id, kind, currency, amount, note, source)
  values (c.id, case when d > 0 then 'REWARD' else 'FINE' end, cur, d, left(coalesce(p_note, ''), 120), 'parent');
end $$;

-- ------------------------------------------------------------------ kid phone functions (no login, device token)

-- Pairing: exchange the 6 digit code for a secret device token. The token is only stored hashed.
create or replace function public.sp_kid_claim(p_code text, p_device_name text) returns jsonb
language plpgsql security definer set search_path = public, extensions as $$
declare c public.sp_children; v_token text; now_ms bigint := public.sp_server_ms();
begin
  delete from public.sp_claim_fails where at < now() - interval '1 hour';
  if (select count(*) from public.sp_claim_fails where at > now() - interval '10 minutes') >= 30 then
    return jsonb_build_object('error', 'too_many');
  end if;
  select * into c from public.sp_children where pair_code = coalesce(p_code, '') for update;
  if not found then
    insert into public.sp_claim_fails default values;
    return jsonb_build_object('error', 'code_invalid');
  end if;
  if c.pair_expires < now_ms then
    return jsonb_build_object('error', 'code_expired');
  end if;
  v_token := encode(gen_random_bytes(24), 'hex');
  update public.sp_children
     set device_token_hash = encode(digest(v_token, 'sha256'), 'hex'),
         device_name = left(coalesce(p_device_name, ''), 60),
         pair_code = null, pair_expires = 0, last_seen = now()
   where id = c.id;
  return jsonb_build_object('family_id', c.family_id, 'child_id', c.id, 'token', v_token, 'server_ms', now_ms);
end $$;

-- Heartbeat + state + server time in one call. Returns null when the token is not valid (= unpaired).
create or replace function public.sp_kid_sync(p_child uuid, p_token text, p_protection boolean, p_version text)
returns jsonb language plpgsql security definer set search_path = public, extensions as $$
begin
  update public.sp_children
     set last_seen = now(),
         protection = coalesce(p_protection, protection),
         app_version = coalesce(left(p_version, 40), app_version)
   where id = p_child and device_token_hash is not null
     and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex');
  if not found then return null; end if;
  return public.sp_kid_state(p_child);
end $$;

create or replace function public.sp_kid_set_apps(p_child uuid, p_token text, p_apps jsonb) returns boolean
language plpgsql security definer set search_path = public, extensions as $$
begin
  update public.sp_children set installed_apps = coalesce(p_apps, '[]'::jsonb)
   where id = p_child and device_token_hash is not null
     and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex');
  return found;
end $$;

-- Applies queued kid actions (redeem / earn). Every action has a client id, so a retry never counts twice.
create or replace function public.sp_kid_apply(p_child uuid, p_token text, p_ops jsonb) returns jsonb
language plpgsql security definer set search_path = public, extensions as $$
declare
  c public.sp_children; f public.sp_families; op jsonb; v_id uuid;
  now_ms bigint := public.sp_server_ms();
  typ text; cur text; cnt bigint; per int; bal bigint; base bigint; mins bigint;
  v_day text; used bigint; g bigint;
begin
  select * into c from public.sp_children
   where id = p_child and device_token_hash is not null
     and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex')
   for update;
  if not found then return null; end if;
  select * into f from public.sp_families where id = c.family_id;

  for op in select value from jsonb_array_elements(case when jsonb_typeof(p_ops) = 'array' then p_ops else '[]'::jsonb end) loop
    if coalesce(op->>'id', '') !~ '^[0-9a-fA-F-]{36}$' then continue; end if;
    v_id := (op->>'id')::uuid;
    if exists (select 1 from public.sp_ledger where child_id = c.id and op_id = v_id) then continue; end if;
    typ := op->>'type';

    if typ = 'redeem' then
      cur := case when op->>'currency' = 'GEM' then 'GEM' else 'STAR' end;
      cnt := least(greatest(coalesce((op->>'count')::bigint, 0), 0), 1000);
      bal := case when cur = 'GEM' then c.gems else c.stars end;
      if cnt > 0 and bal >= cnt then
        per := case when cur = 'GEM' then f.gem_min else f.star_min end;
        mins := cnt * per;
        -- the kid phone may have redeemed while offline: count from that moment, never from the future
        base := greatest(c.unlock_until, least(coalesce((op->>'at')::bigint, now_ms), now_ms + 60000));
        if cur = 'GEM' then c.gems := c.gems - cnt; else c.stars := c.stars - cnt; end if;
        c.unlock_until := base + mins * 60000;
        insert into public.sp_ledger(child_id, kind, currency, amount, note, source, op_id)
        values (c.id, 'REDEEM', cur, -cnt, '+' || mins || ' min', 'kid', v_id);
      end if;

    elsif typ = 'earn' then
      cnt := least(greatest(coalesce((op->>'amount')::bigint, 0), 0), 10);
      v_day := coalesce(nullif(op->>'day', ''), to_char(now() at time zone 'Asia/Kuala_Lumpur', 'YYYYMMDD'));
      v_day := least(v_day, to_char((now() at time zone 'UTC') + interval '15 hours', 'YYYYMMDD'));
      v_day := greatest(v_day, c.earn_day);
      used := case when c.earn_day = v_day then c.earn_today else 0 end;
      g := least(cnt, f.daily_cap - used);
      if g > 0 then
        c.stars := c.stars + g;
        c.earn_day := v_day;
        c.earn_today := used + g;
        insert into public.sp_ledger(child_id, kind, currency, amount, note, source, op_id)
        values (c.id, 'EARN', 'STAR', g, left(coalesce(op->>'note', ''), 120), left(coalesce(op->>'source', ''), 60), v_id);
      end if;
    end if;
  end loop;

  update public.sp_children
     set stars = c.stars, gems = c.gems, unlock_until = c.unlock_until,
         earn_day = c.earn_day, earn_today = c.earn_today
   where id = c.id;
  return public.sp_kid_state(c.id);
end $$;

-- ------------------------------------------------------------------ row level security (parents only)

alter table public.sp_families enable row level security;
alter table public.sp_members enable row level security;
alter table public.sp_children enable row level security;
alter table public.sp_ledger enable row level security;
alter table public.sp_claim_fails enable row level security;

drop policy if exists sp_families_select on public.sp_families;
drop policy if exists sp_families_update on public.sp_families;
drop policy if exists sp_members_select on public.sp_members;
drop policy if exists sp_children_all on public.sp_children;
drop policy if exists sp_ledger_select on public.sp_ledger;

create policy sp_families_select on public.sp_families for select to authenticated
  using (public.sp_is_member(id));
create policy sp_families_update on public.sp_families for update to authenticated
  using (public.sp_is_member(id)) with check (public.sp_is_member(id));
create policy sp_members_select on public.sp_members for select to authenticated
  using (user_id = (select auth.uid()));
create policy sp_children_all on public.sp_children for all to authenticated
  using (public.sp_is_member(family_id)) with check (public.sp_is_member(family_id));
create policy sp_ledger_select on public.sp_ledger for select to authenticated
  using (exists (select 1 from public.sp_children c where c.id = child_id and public.sp_is_member(c.family_id)));

revoke all on public.sp_families, public.sp_members, public.sp_children, public.sp_ledger, public.sp_claim_fails from anon;
revoke all on public.sp_claim_fails from authenticated;
revoke insert, delete, truncate on public.sp_ledger from authenticated;
revoke insert, delete, truncate on public.sp_members from authenticated;
revoke insert on public.sp_families from authenticated;

-- ------------------------------------------------------------------ function permissions

revoke all on function public.sp_server_ms() from public, anon, authenticated;
revoke all on function public.sp_is_member(uuid) from public, anon, authenticated;
revoke all on function public.sp_kid_state(uuid) from public, anon, authenticated;
revoke all on function public.sp_create_family(text, text, text, jsonb) from public, anon, authenticated;
revoke all on function public.sp_create_pair_code(uuid) from public, anon, authenticated;
revoke all on function public.sp_adjust_points(uuid, text, bigint, text) from public, anon, authenticated;
revoke all on function public.sp_kid_claim(text, text) from public, anon, authenticated;
revoke all on function public.sp_kid_sync(uuid, text, boolean, text) from public, anon, authenticated;
revoke all on function public.sp_kid_set_apps(uuid, text, jsonb) from public, anon, authenticated;
revoke all on function public.sp_kid_apply(uuid, text, jsonb) from public, anon, authenticated;

grant execute on function public.sp_server_ms() to anon, authenticated;
grant execute on function public.sp_is_member(uuid) to authenticated;
grant execute on function public.sp_create_family(text, text, text, jsonb) to authenticated;
grant execute on function public.sp_create_pair_code(uuid) to authenticated;
grant execute on function public.sp_adjust_points(uuid, text, bigint, text) to authenticated;
grant execute on function public.sp_kid_claim(text, text) to anon, authenticated;
grant execute on function public.sp_kid_sync(uuid, text, boolean, text) to anon, authenticated;
grant execute on function public.sp_kid_set_apps(uuid, text, jsonb) to anon, authenticated;
grant execute on function public.sp_kid_apply(uuid, text, jsonb) to anon, authenticated;
