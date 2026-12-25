ALTER TABLE public.auth_identities
    ADD COLUMN google_link_id uuid,
    ADD CONSTRAINT ck_auth_identities_google_link CHECK (
        google_link_id IS NULL OR issuer = 'https://accounts.google.com'
    );

CREATE UNIQUE INDEX ix_auth_identities_google_link
    ON public.auth_identities (user_id) WHERE google_link_id IS NOT NULL;
