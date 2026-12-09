-- Kid phone can read its own history; parent can toggle one allowed app atomically.

create or replace function public.sp_kid_ledger(p_child uuid, p_token text, p_limit int default 60) returns jsonb
language plpgsql security definer set search_path = public, extensions as $$
begin
  if not exists (
    select 1 from public.sp_children
     where id = p_child and device_token_hash is not null
       and device_token_hash = encode(digest(coalesce(p_token, ''), 'sha256'), 'hex')
  ) then
    return null;
  end if;
  return coalesce((
    select jsonb_agg(x) from (
      select id, kind, currency, amount, note, source, (extract(epoch from at) * 1000)::bigint as at_ms
        from public.sp_ledger where child_id = p_child
       order by at desc limit least(greatest(coalesce(p_limit, 60), 1), 200)
    ) x
  ), '[]'::jsonb);
end $$;

-- security invoker (default): row level security still decides who may change the child
create or replace function public.sp_set_app_allowed(p_child uuid, p_pkg text, p_allowed boolean) returns void
language sql set search_path = public as $$
  update public.sp_children
     set allowed_apps = case
       when p_allowed then (case when allowed_apps ? p_pkg then allowed_apps else allowed_apps || to_jsonb(p_pkg) end)
       else coalesce((select jsonb_agg(v) from jsonb_array_elements(allowed_apps) v where (v #>> '{}') <> p_pkg), '[]'::jsonb)
     end
   where id = p_child
$$;

revoke all on function public.sp_kid_ledger(uuid, text, int) from public, anon, authenticated;
revoke all on function public.sp_set_app_allowed(uuid, text, boolean) from public, anon, authenticated;
grant execute on function public.sp_kid_ledger(uuid, text, int) to anon, authenticated;
grant execute on function public.sp_set_app_allowed(uuid, text, boolean) to authenticated;

alter function public.sp_server_ms() set search_path = pg_catalog, public;
