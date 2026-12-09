-- Family join code (a second parent joins with a code), parent list, and tasks.
-- A task is given to a child with a star and gem reward.
--   mode UNLOCK : the phone stays locked until the task is done and a parent approves it.
--   mode REWARD : nothing is locked, the reward is only added when a parent approves it.
-- Flow: open -> (child taps "I did it", or a parent marks it done) -> done -> parent approves -> approved (reward paid).

-- ------------------------------------------------------------------ join code + parent list

alter table public.sp_members add column if not exists joined_at timestamptz not null default now();
alter table public.sp_families add column if not exists join_code text;

-- 6 characters, no I / O / 0 / 1 so they are easy to read out loud
create or replace function public.sp_new_join_code() returns text
language plpgsql set search_path = public, extensions as $$
declare
  alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  code text; b bytea; i int; n int := 0;
begin
  loop
    b := gen_random_bytes(6);
    code := '';
    for i in 0..5 loop
      code := code || substr(alphabet, (get_byte(b, i) % 32) + 1, 1);
    end loop;
    exit when not exists (select 1 from public.sp_families where join_code = code);
    n := n + 1;
    if n > 30 then raise exception 'no_code'; end if;
  end loop;
  return code;
end $$;

update public.sp_families set join_code = public.sp_new_join_code() where join_code is null;
create unique index if not exists sp_families_join_code_key on public.sp_families(join_code);

create or replace function public.sp_create_family(p_name text, p_pin_salt text, p_pin_hash text, p_presets jsonb)
returns uuid language plpgsql security definer set search_path = public, extensions as $$
declare v_uid uuid := auth.uid(); v_id uuid;
begin
  if v_uid is null then raise exception 'not_authenticated'; end if;
  insert into public.sp_families(name, pin_salt, pin_hash, presets, join_code)
  values (left(coalesce(p_name, ''), 80), coalesce(p_pin_salt, ''), coalesce(p_pin_hash, ''),
          coalesce(p_presets, '[]'::jsonb), public.sp_new_join_code())
  returning id into v_id;
  insert into public.sp_members(family_id, user_id) values (v_id, v_uid);
  return v_id;
end $$;

-- wrong codes are counted per user (a failed call must not roll the count back, so errors are returned, not raised)
create table if not exists public.sp_join_fails (
  user_id uuid not null,
  at timestamptz not null default now()
);
alter table public.sp_join_fails enable row level security;
revoke all on public.sp_join_fails from anon, authenticated;

create or replace function public.sp_join_family(p_code text) returns jsonb
language plpgsql security definer set search_path = public, extensions as $$
declare v_uid uuid := auth.uid(); v_code text; v_fid uuid;
begin
  if v_uid is null then raise exception 'not_authenticated'; end if;
  if exists (select 1 from public.sp_members where user_id = v_uid) then
    return jsonb_build_object('error', 'already_member');
  end if;
  delete from public.sp_join_fails where at < now() - interval '1 hour';
  if (select count(*) from public.sp_join_fails where user_id = v_uid and at > now() - interval '10 minutes') >= 8 then
    return jsonb_build_object('error', 'too_many');
  end if;
  v_code := upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g'));
  select id into v_fid from public.sp_families where join_code = v_code;
  if v_fid is null then
    insert into public.sp_join_fails(user_id) values (v_uid);
    return jsonb_build_object('error', 'invalid_code');
  end if;
  insert into public.sp_members(family_id, user_id) values (v_fid, v_uid);
  return jsonb_build_object('family_id', v_fid);
end $$;

create or replace function public.sp_regen_join_code(p_family uuid) returns text
language plpgsql security definer set search_path = public, extensions as $$
declare v_code text;
begin
  if not public.sp_is_member(p_family) then raise exception 'forbidden'; end if;
  v_code := public.sp_new_join_code();
  update public.sp_families set join_code = v_code where id = p_family;
  return v_code;
end $$;

create or replace function public.sp_family_members(p_family uuid) returns jsonb
language plpgsql security definer set search_path = public, auth, extensions as $$
begin
  if not public.sp_is_member(p_family) then raise exception 'forbidden'; end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object('id', m.user_id, 'email', coalesce(u.email, ''), 'me', m.user_id = auth.uid())
                     order by m.joined_at)
      from public.sp_members m left join auth.users u on u.id = m.user_id
     where m.family_id = p_family
  ), '[]'::jsonb);
end $$;

create or replace function public.sp_remove_member(p_family uuid, p_user uuid) returns void
language plpgsql security definer set search_path = public, extensions as $$
begin
  if not public.sp_is_member(p_family) then raise exception 'forbidden'; end if;
  if p_user = auth.uid() then raise exception 'cannot_remove_self'; end if;
  delete from public.sp_members where family_id = p_family and user_id = p_user;
end $$;

-- ------------------------------------------------------------------ tasks

create table if not exists public.sp_tasks (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.sp_families(id) on delete cascade,
  child_id uuid not null references public.sp_children(id) on delete cascade,
  title text not null,
  stars int not null default 0 check (stars between 0 and 1000),
  gems int not null default 0 check (gems between 0 and 1000),
  mode text not null default 'REWARD' check (mode in ('UNLOCK', 'REWARD')),
  status text not null default 'open' check (status in ('open', 'done', 'approved', 'cancelled')),
  created_by text not null default '',
  created_at timestamptz not null default now(),
  done_at timestamptz,
  decided_at timestamptz
);
create index if not exists sp_tasks_family_idx on public.sp_tasks(family_id, status);
create index if not exists sp_tasks_child_idx on public.sp_tasks(child_id, status);

alter table public.sp_tasks enable row level security;
drop policy if exists sp_tasks_select on public.sp_tasks;
create policy sp_tasks_select on public.sp_tasks for select to authenticated
  using (public.sp_is_member(family_id));
revoke all on public.sp_tasks from anon;
revoke insert, update, delete, truncate on public.sp_tasks from authenticated;

-- parent: give a task
create or replace function public.sp_give_task(p_child uuid, p_title text, p_stars int, p_gems int, p_mode text)
returns uuid language plpgsql security definer set search_path = public, auth, extensions as $$
declare c public.sp_children; v_id uuid; v_email text; v_mode text; v_title text;
begin
  select * into c from public.sp_children where id = p_child;
  if not found or not public.sp_is_member(c.family_id) then raise exception 'forbidden'; end if;
  v_title := left(btrim(coalesce(p_title, '')), 120);
  if v_title = '' then raise exception 'title_required'; end if;
  v_mode := case when p_mode = 'UNLOCK' then 'UNLOCK' else 'REWARD' end;
  select email into v_email from auth.users where id = auth.uid();
  insert into public.sp_tasks(family_id, child_id, title, stars, gems, mode, created_by)
  values (c.family_id, c.id, v_title,
          least(greatest(coalesce(p_stars, 0), 0), 1000), least(greatest(coalesce(p_gems, 0), 0), 1000),
          v_mode, coalesce(v_email, ''))
  returning id into v_id;
  return v_id;
end $$;

-- parent: approve (the reward is paid) or send back to the child
create or replace function public.sp_decide_task(p_task uuid, p_approve boolean) returns void
language plpgsql security definer set search_path = public, extensions as $$
declare t public.sp_tasks;
begin
  select * into t from public.sp_tasks where id = p_task for update;
  if not found or not public.sp_is_member(t.family_id) then raise exception 'forbidden'; end if;
  if t.status not in ('open', 'done') then return; end if;
  if p_approve then
    update public.sp_tasks
       set status = 'approved', decided_at = now(), done_at = coalesce(done_at, now())
     where id = t.id;
    if t.stars > 0 then
      update public.sp_children set stars = stars + t.stars where id = t.child_id;
      insert into public.sp_ledger(child_id, kind, currency, amount, note, source)
      values (t.child_id, 'REWARD', 'STAR', t.stars, left('📝 ' || t.title, 120), 'task');
    end if;
    if t.gems > 0 then
      update public.sp_children set gems = gems + t.gems where id = t.child_id;
      insert into public.sp_ledger(child_id, kind, currency, amount, note, source)
      values (t.child_id, 'REWARD', 'GEM', t.gems, left('📝 ' || t.title, 120), 'task');
    end if;
  else
    update public.sp_tasks set status = 'open', done_at = null where id = t.id;
  end if;
end $$;

create or replace function public.sp_cancel_task(p_task uuid) returns void
language plpgsql security definer set search_path = public, extensions as $$
declare t public.sp_tasks;
begin
  select * into t from public.sp_tasks where id = p_task for update;
  if not found or not public.sp_is_member(t.family_id) then raise exception 'forbidden'; end if;
  update public.sp_tasks set status = 'cancelled', decided_at = now()
   where id = t.id and status in ('open', 'done');
end $$;

-- kid phone: "I did it"
create or replace function public.sp_kid_task_done(p_child uuid, p_token text, p_task uuid) returns boolean
language plpgsql security definer set search_path = public, extensions as $$
begin
  if not exists (
    select 1 from public.sp_children
     where id = p_child and device_token_hash is not null
       and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex')
  ) then
    return false;
  end if;
  update public.sp_tasks set status = 'done', done_at = now()
   where id = p_task and child_id = p_child and status = 'open';
  return found;
end $$;

-- kid state now carries the open tasks (open and waiting for approval)
create or replace function public.sp_kid_state(p_child uuid) returns jsonb
language sql security definer set search_path = public, extensions as $$
  select jsonb_build_object(
    'id', c.id, 'family_id', c.family_id, 'name', c.name, 'emoji', c.emoji,
    'birth_date', c.birth_date, 'avatar_ver', case when c.has_avatar then c.avatar_ver else 0 end,
    'paired', true, 'device_name', c.device_name,
    'last_seen_ms', (extract(epoch from c.last_seen) * 1000)::bigint,
    'stars', c.stars, 'gems', c.gems,
    'command', c.command, 'unlock_until', c.unlock_until, 'update_req', c.update_req,
    'schedules', c.schedules, 'allowed_apps', c.allowed_apps,
    'earn_day', c.earn_day, 'earn_today', c.earn_today,
    'protection', c.protection, 'app_version', c.app_version,
    'star_min', f.star_min, 'gem_min', f.gem_min, 'daily_cap', f.daily_cap,
    'pin_salt', f.pin_salt, 'pin_hash', f.pin_hash,
    'tasks', coalesce((
      select jsonb_agg(jsonb_build_object('id', t.id, 't', t.title, 's', t.stars, 'g', t.gems, 'm', t.mode, 'st', t.status)
                       order by t.created_at)
        from public.sp_tasks t where t.child_id = c.id and t.status in ('open', 'done')
    ), '[]'::jsonb),
    'server_ms', public.sp_server_ms())
  from public.sp_children c join public.sp_families f on f.id = c.family_id
  where c.id = p_child
$$;

-- ------------------------------------------------------------------ permissions

revoke all on function public.sp_new_join_code() from public, anon, authenticated;
revoke all on function public.sp_join_family(text) from public, anon, authenticated;
revoke all on function public.sp_regen_join_code(uuid) from public, anon, authenticated;
revoke all on function public.sp_family_members(uuid) from public, anon, authenticated;
revoke all on function public.sp_remove_member(uuid, uuid) from public, anon, authenticated;
revoke all on function public.sp_give_task(uuid, text, int, int, text) from public, anon, authenticated;
revoke all on function public.sp_decide_task(uuid, boolean) from public, anon, authenticated;
revoke all on function public.sp_cancel_task(uuid) from public, anon, authenticated;
revoke all on function public.sp_kid_task_done(uuid, text, uuid) from public, anon, authenticated;
revoke all on function public.sp_kid_state(uuid) from public, anon, authenticated;

grant execute on function public.sp_join_family(text) to authenticated;
grant execute on function public.sp_regen_join_code(uuid) to authenticated;
grant execute on function public.sp_family_members(uuid) to authenticated;
grant execute on function public.sp_remove_member(uuid, uuid) to authenticated;
grant execute on function public.sp_give_task(uuid, text, int, int, text) to authenticated;
grant execute on function public.sp_decide_task(uuid, boolean) to authenticated;
grant execute on function public.sp_cancel_task(uuid) to authenticated;
grant execute on function public.sp_kid_task_done(uuid, text, uuid) to anon, authenticated;
