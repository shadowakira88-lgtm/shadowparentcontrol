-- Lock all apps mode, approval of newly installed apps on the kid phone, remote update request.

alter table public.sp_children drop constraint if exists sp_children_command_check;
alter table public.sp_children add constraint sp_children_command_check
  check (command in ('AUTO','LOCKED','UNLOCKED','APPLOCK'));

alter table public.sp_children add column if not exists update_req bigint not null default 0;

create table if not exists public.sp_app_requests (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.sp_families(id) on delete cascade,
  child_id uuid not null references public.sp_children(id) on delete cascade,
  pkg text not null,
  label text not null default '',
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  decided_by text not null default '',
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  unique (child_id, pkg)
);
create index if not exists sp_app_requests_family_idx on public.sp_app_requests(family_id, status);

alter table public.sp_app_requests enable row level security;
drop policy if exists sp_app_requests_select on public.sp_app_requests;
create policy sp_app_requests_select on public.sp_app_requests
  for select to authenticated using (public.sp_is_member(family_id));

-- kid phone: report new apps, report approvals made with the parent PIN, read back every decision
create or replace function public.sp_kid_apps(p_child uuid, p_token text, p_new jsonb, p_pin jsonb)
returns jsonb language plpgsql security definer set search_path = public, extensions as $$
declare
  fid uuid;
  it jsonb;
begin
  select family_id into fid from public.sp_children
   where id = p_child and device_token_hash is not null
     and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex');
  if fid is null then return null; end if;

  for it in select * from jsonb_array_elements(coalesce(p_new, '[]'::jsonb)) loop
    insert into public.sp_app_requests(family_id, child_id, pkg, label)
    values (fid, p_child, left(it->>'p', 200), left(coalesce(it->>'l', ''), 120))
    on conflict (child_id, pkg) do nothing;
  end loop;

  update public.sp_app_requests
     set status = 'approved', decided_by = 'pin', decided_at = now()
   where child_id = p_child and status <> 'approved'
     and pkg in (select v #>> '{}' from jsonb_array_elements(coalesce(p_pin, '[]'::jsonb)) v);

  return coalesce((select jsonb_agg(jsonb_build_object('p', pkg, 'l', label, 's', status))
                     from public.sp_app_requests where child_id = p_child), '[]'::jsonb);
end $$;

-- parent: approve or reject
create or replace function public.sp_decide_app(p_child uuid, p_pkg text, p_approve boolean) returns void
language plpgsql security definer set search_path = public, extensions as $$
declare fid uuid;
begin
  select family_id into fid from public.sp_children where id = p_child;
  if fid is null or not public.sp_is_member(fid) then raise exception 'not allowed'; end if;
  update public.sp_app_requests
     set status = case when p_approve then 'approved' else 'rejected' end,
         decided_by = 'parent', decided_at = now()
   where child_id = p_child and pkg = p_pkg;
end $$;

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
    'server_ms', public.sp_server_ms())
  from public.sp_children c join public.sp_families f on f.id = c.family_id
  where c.id = p_child
$$;

revoke all on function public.sp_kid_apps(uuid, text, jsonb, jsonb) from public, anon, authenticated;
revoke all on function public.sp_decide_app(uuid, text, boolean) from public, anon, authenticated;
revoke all on function public.sp_kid_state(uuid) from public, anon, authenticated;
grant execute on function public.sp_kid_apps(uuid, text, jsonb, jsonb) to anon, authenticated;
grant execute on function public.sp_decide_app(uuid, text, boolean) to authenticated;
