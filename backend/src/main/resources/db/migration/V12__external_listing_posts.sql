CREATE TABLE public.external_listing_posts (
    id uuid PRIMARY KEY,
    source_key text NOT NULL UNIQUE,
    source_url text NOT NULL,
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 160),
    note text NOT NULL CHECK (char_length(note) <= 1000),
    city text NOT NULL CHECK (char_length(city) BETWEEN 1 AND 120),
    locality text NOT NULL CHECK (char_length(locality) BETWEEN 1 AND 120),
    category text NOT NULL,
    flat_rental_mode text,
    latitude numeric(4,2) NOT NULL CHECK (latitude BETWEEN 6.5 AND 37.5 AND mod(latitude, 0.02) = 0.01),
    longitude numeric(4,2) NOT NULL CHECK (longitude BETWEEN 68 AND 97.5 AND mod(longitude, 0.02) = 0.01),
    location geography(Point,4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(longitude, latitude),4326)::geography) STORED NOT NULL,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    published_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK ((category = 'FLAT' AND flat_rental_mode IS NOT NULL AND flat_rental_mode IN ('ENTIRE_FLAT', 'ROOM'))
        OR (category = 'PG_HOSTEL' AND flat_rental_mode IS NULL))
);

CREATE INDEX external_posts_published ON public.external_listing_posts (published_at DESC, id) WHERE published_at IS NOT NULL;
CREATE INDEX external_posts_city_locality ON public.external_listing_posts (city, locality) WHERE published_at IS NOT NULL;
CREATE INDEX external_posts_location ON public.external_listing_posts USING gist (location) WHERE published_at IS NOT NULL;
