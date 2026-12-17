-- ============================================================================
-- NEXUS OS - Esquema public_profile (avatar_url, preferred_language) + Watch Rooms
-- Proyecto Nhost: ttygwjniacijmdcrfgig (eu-central-1)
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Ampliar public_profile con avatar_url y preferred_language
ALTER TABLE public.public_profile
  ADD COLUMN IF NOT EXISTS avatar_url text,
  ADD COLUMN IF NOT EXISTS preferred_language text NOT NULL DEFAULT 'es';

-- 2. Tabla watch_rooms (Salas de Cine sincronizadas)
CREATE TABLE IF NOT EXISTS public.watch_rooms (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  host_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  video_url text NOT NULL,
  episode_list jsonb NOT NULL DEFAULT '[]'::jsonb,
  current_episode_index integer NOT NULL DEFAULT 0,
  is_playing boolean NOT NULL DEFAULT false,
  current_time_seconds double precision NOT NULL DEFAULT 0,
  updated_at timestamptz NOT NULL DEFAULT now(),
  title text NOT NULL,
  description text NOT NULL DEFAULT '',
  is_public boolean NOT NULL DEFAULT true,
  invite_code text UNIQUE
);

CREATE INDEX IF NOT EXISTS idx_watch_rooms_public_updated
  ON public.watch_rooms(is_public, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_watch_rooms_host
  ON public.watch_rooms(host_user_id);

-- 3. Tabla watch_room_members (Miembros inscritos en cada sala)
CREATE TABLE IF NOT EXISTS public.watch_room_members (
  room_id uuid NOT NULL REFERENCES public.watch_rooms(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  joined_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (room_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_watch_room_members_user
  ON public.watch_room_members(user_id);

-- ============================================================================
-- PERMISOS RECOMENDADOS EN HASURA:
-- 1) public_profile:
--    - rol user: SELECT own row (user_id = X-Hasura-User-Id),
--      columns: id, user_id, esVIP, avatar_url, preferred_language.
--      UPDATE own row ONLY columns: ["avatar_url", "preferred_language"] (sin esVIP ni tx_hash).
-- 2) watch_rooms & watch_room_members:
--    - rol user: SELECT, INSERT, UPDATE, DELETE configurados según reglas Nhost.
-- ============================================================================
