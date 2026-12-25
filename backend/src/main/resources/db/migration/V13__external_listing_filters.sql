ALTER TABLE public.external_listing_posts
    ADD COLUMN monthly_rent integer CHECK (monthly_rent > 0),
    ADD COLUMN bedrooms integer CHECK (bedrooms IS NULL OR (category = 'FLAT' AND bedrooms >= 0)),
    ADD COLUMN has_wifi boolean,
    ADD COLUMN has_gym boolean,
    ADD COLUMN has_swimming_pool boolean;
