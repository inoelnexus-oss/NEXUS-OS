-- ============================================================================
-- NEXUS OS VIP - Nhost PostgreSQL Schema & Auto-Profile Trigger
-- Proyecto: ttygwjniacijmdcrfgig (eu-central-1)
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Asegurar tabla public.public_profile con columna anti-replay tx_hash UNIQUE
CREATE TABLE IF NOT EXISTS public.public_profile (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL UNIQUE REFERENCES auth.users(id) ON DELETE CASCADE,
  "esVIP" boolean NOT NULL DEFAULT false,
  tx_hash text UNIQUE
);

ALTER TABLE public.public_profile
  ADD COLUMN IF NOT EXISTS "esVIP" boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS tx_hash text;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_constraint
    WHERE conname = 'public_profile_tx_hash_key'
      AND conrelid = 'public.public_profile'::regclass
  ) THEN
    ALTER TABLE public.public_profile
      ADD CONSTRAINT public_profile_tx_hash_key UNIQUE (tx_hash);
  END IF;
END
$$;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_constraint
    WHERE conname = 'public_profile_user_id_key'
      AND conrelid = 'public.public_profile'::regclass
  ) THEN
    ALTER TABLE public.public_profile
      ADD CONSTRAINT public_profile_user_id_key UNIQUE (user_id);
  END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_public_profile_user_id
  ON public.public_profile(user_id);

CREATE INDEX IF NOT EXISTS idx_public_profile_tx_hash
  ON public.public_profile(tx_hash)
  WHERE tx_hash IS NOT NULL;

-- 2. Trigger automatico: crear fila en public_profile al registrarse en auth.users
CREATE OR REPLACE FUNCTION public.handle_new_user_public_profile()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
  INSERT INTO public.public_profile (user_id, "esVIP", tx_hash)
  VALUES (NEW.id, false, NULL)
  ON CONFLICT (user_id) DO NOTHING;
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS on_auth_user_created_public_profile ON auth.users;

CREATE TRIGGER on_auth_user_created_public_profile
  AFTER INSERT ON auth.users
  FOR EACH ROW
  EXECUTE FUNCTION public.handle_new_user_public_profile();

-- 3. Backfill idempotente para usuarios ya existentes sin fila en public_profile
INSERT INTO public.public_profile (user_id, "esVIP", tx_hash)
SELECT u.id, false, NULL
FROM auth.users u
ON CONFLICT (user_id) DO NOTHING;

-- ============================================================================
-- PERMISOS OBLIGATORIOS EN HASURA CONSOLE (public_profile):
-- - Rol "user":
--     SELECT:
--       Filter: {"user_id":{"_eq":"X-Hasura-User-Id"}}
--       Columns: ["id", "user_id", "esVIP"]
--     INSERT / UPDATE / DELETE: DENEGADO (sin reglas para rol "user")
-- - Rol "admin":
--     Acceso completo exclusivo desde backend con NHOST_ADMIN_SECRET
-- ============================================================================
