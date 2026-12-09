-- Child profile: date of birth and a small profile photo (320x320 JPEG, base64).

alter table public.sp_children
  add column if not exists birth_date date,
  add column if not exists avatar text,
  add column if not exists avatar_ver int not null default 0;
alter table public.sp_children
  add column if not exists has_avatar boolean generated always as (avatar is not null) stored;
alter table public.sp_children drop constraint if exists sp_children_avatar_size;
alter table public.sp_children add constraint sp_children_avatar_size check (avatar is null or length(avatar) <= 150000);

-- parent (row level security decides who may change the child)
create or replace function public.sp_set_avatar(p_child uuid, p_data text) returns void
language sql set search_path = public as $$
  update public.sp_children set avatar = nullif(p_data, ''), avatar_ver = avatar_ver + 1 where id = p_child
$$;

-- kid phone fetches its own photo only when avatar_ver changes
create or replace function public.sp_kid_avatar(p_child uuid, p_token text) returns text
language plpgsql security definer set search_path = public, extensions as $$
declare v text;
begin
  select avatar into v from public.sp_children
   where id = p_child and device_token_hash is not null
     and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex');
  return v;
end $$;

create or replace function public.sp_kid_state(p_child uuid) returns jsonb
language sql security definer set search_path = public, extensions as $$
  select jsonb_build_object(
    'id', c.id, 'family_id', c.family_id, 'name', c.name, 'emoji', c.emoji,
    'birth_date', c.birth_date, 'avatar_ver', case when c.has_avatar then c.avatar_ver else 0 end,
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

revoke all on function public.sp_set_avatar(uuid, text) from public, anon, authenticated;
revoke all on function public.sp_kid_avatar(uuid, text) from public, anon, authenticated;
revoke all on function public.sp_kid_state(uuid) from public, anon, authenticated;
grant execute on function public.sp_set_avatar(uuid, text) to authenticated;
grant execute on function public.sp_kid_avatar(uuid, text) to anon, authenticated;
