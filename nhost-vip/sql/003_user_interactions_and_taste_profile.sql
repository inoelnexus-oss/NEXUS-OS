-- Reference schema for Nhost tables already configured in project ttygwjniacijmdcrfgig:
-- 1) user_interactions: append-only interaction log per user
-- 2) user_taste_profile: materialized genre/tag weight profile updated via trigger

CREATE TABLE IF NOT EXISTS public.user_interactions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE CASCADE,
  item_id text NOT NULL,
  event_type text NOT NULL CHECK (event_type IN ('like', 'dislike', 'view_start', 'view_complete', 'skip')),
  metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_user_interactions_user_created
  ON public.user_interactions (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_user_interactions_item_event
  ON public.user_interactions (item_id, event_type);

CREATE TABLE IF NOT EXISTS public.user_taste_profile (
  user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  genre_weights jsonb NOT NULL DEFAULT '{}'::jsonb,
  tag_weights jsonb NOT NULL DEFAULT '{}'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION public.update_user_taste_profile_on_interaction()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
  delta double precision := 0;
  g text;
  t text;
  g_map jsonb;
  t_map jsonb;
BEGIN
  delta := CASE NEW.event_type
    WHEN 'like' THEN 3.0
    WHEN 'view_complete' THEN 2.5
    WHEN 'view_start' THEN 0.8
    WHEN 'skip' THEN -1.0
    WHEN 'dislike' THEN -3.0
    ELSE 0.0
  END;

  INSERT INTO public.user_taste_profile (user_id, genre_weights, tag_weights, updated_at)
  VALUES (NEW.user_id, '{}'::jsonb, '{}'::jsonb, now())
  ON CONFLICT (user_id) DO NOTHING;

  SELECT genre_weights, tag_weights INTO g_map, t_map
  FROM public.user_taste_profile
  WHERE user_id = NEW.user_id
  FOR UPDATE;

  IF NEW.metadata ? 'genres' AND jsonb_typeof(NEW.metadata->'genres') = 'array' THEN
    FOR g IN SELECT lower(btrim(value)) FROM jsonb_array_elements_text(NEW.metadata->'genres') LOOP
      IF g <> '' THEN
        g_map := jsonb_set(g_map, ARRAY[g], to_jsonb(COALESCE((g_map->>g)::double precision, 0) + delta), true);
      END IF;
    END LOOP;
  END IF;

  IF NEW.metadata ? 'tags' AND jsonb_typeof(NEW.metadata->'tags') = 'array' THEN
    FOR t IN SELECT lower(btrim(value)) FROM jsonb_array_elements_text(NEW.metadata->'tags') LOOP
      IF t <> '' THEN
        t_map := jsonb_set(t_map, ARRAY[t], to_jsonb(COALESCE((t_map->>t)::double precision, 0) + delta), true);
      END IF;
    END LOOP;
  END IF;

  UPDATE public.user_taste_profile
  SET genre_weights = g_map,
      tag_weights = t_map,
      updated_at = now()
  WHERE user_id = NEW.user_id;

  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS on_interaction_insert ON public.user_interactions;
CREATE TRIGGER on_interaction_insert
AFTER INSERT ON public.user_interactions
FOR EACH ROW
EXECUTE FUNCTION public.update_user_taste_profile_on_interaction();
