package in.opennest.listing.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import in.opennest.common.RequestFailure;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ExternalListingStore {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    ExternalListingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        named = new NamedParameterJdbcTemplate(jdbc);
    }

    Map<String, Object> page(ListingSearch search, ListingStore store) {
        long count = jdbc.queryForObject("select count(*) from external_listing_posts", Long.class);
        var rows = jdbc.queryForList("select * from external_listing_posts order by created_at desc, id limit ? offset ?",
                search.size(), (long) search.page() * search.size());
        return store.pageResponse(search, count, rows.stream().map(ExternalListingStore::adminPost).toList());
    }

    Map<String, Object> find(UUID id) {
        var rows = jdbc.queryForList("select * from external_listing_posts where id = ?", id);
        if (rows.isEmpty()) throw new RequestFailure(RequestFailure.Kind.NOT_FOUND);
        return adminPost(rows.getFirst());
    }

    Map<String, Object> create(ExternalListingPost post) {
        return write("""
                insert into external_listing_posts (id, source_key, source_url, title, note, city, locality, category,
                    flat_rental_mode, latitude, longitude, monthly_rent, bedrooms, has_wifi, has_gym, has_swimming_pool)
                values (:id, :sourceKey, :sourceUrl, :title, :note, :city, :locality, :category, :mode, :latitude, :longitude,
                    :rent, :bedrooms, :wifi, :gym, :pool)
                returning *
                """, values(UUID.randomUUID(), post));
    }

    Map<String, Object> update(UUID id, ExternalListingPost post, long version) {
        var values = values(id, post);
        values.put("version", version);
        return write("""
                update external_listing_posts set source_key = :sourceKey, source_url = :sourceUrl, title = :title,
                    note = :note, city = :city, locality = :locality, category = :category, flat_rental_mode = :mode,
                    latitude = :latitude, longitude = :longitude, monthly_rent = :rent, bedrooms = :bedrooms,
                    has_wifi = :wifi, has_gym = :gym, has_swimming_pool = :pool, version = version + 1
                where id = :id and version = :version
                returning *
                """, values);
    }

    Map<String, Object> publication(UUID id, long version, boolean published) {
        return write("""
                update external_listing_posts set version = version + 1,
                    published_at = case when :published then coalesce(published_at, statement_timestamp()) else null end
                where id = :id and version = :version
                returning *
                """, Map.of("id", id, "version", version, "published", published));
    }

    private Map<String, Object> write(String sql, Map<String, Object> values) {
        List<Map<String, Object>> rows;
        try { rows = named.queryForList(sql, values); }
        catch (DuplicateKeyException failure) { throw new RequestFailure(RequestFailure.Kind.CONFLICT); }
        if (rows.isEmpty()) {
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                    "select exists (select 1 from external_listing_posts where id = ?)", Boolean.class, values.get("id")));
            throw new RequestFailure(exists ? RequestFailure.Kind.CONFLICT : RequestFailure.Kind.NOT_FOUND);
        }
        return adminPost(rows.getFirst());
    }

    private LinkedHashMap<String, Object> values(UUID id, ExternalListingPost post) {
        var values = new LinkedHashMap<String, Object>();
        values.put("id", id);
        values.put("sourceKey", post.sourceKey());
        values.put("sourceUrl", post.sourceUrl());
        values.put("title", post.title());
        values.put("note", post.note());
        values.put("city", post.city());
        values.put("locality", post.locality());
        values.put("category", post.category());
        values.put("mode", post.flatRentalMode());
        values.put("latitude", post.latitude());
        values.put("longitude", post.longitude());
        values.put("rent", post.monthlyRent());
        values.put("bedrooms", post.bedrooms());
        values.put("wifi", post.wifi());
        values.put("gym", post.gym());
        values.put("pool", post.pool());
        return values;
    }

    static Map<String, Object> publicPost(Map<String, Object> row) {
        var post = new LinkedHashMap<String, Object>();
        for (String key : List.of("id", "title", "note", "city", "locality", "category")) post.put(key, row.get(key));
        post.put("source", "HOUSING_COM");
        post.put("sourceUrl", row.get("source_url"));
        post.put("flatRentalMode", row.get("flat_rental_mode"));
        ListingStore.addRentAndAmenities(post, row);
        post.put("publicLocation", Map.of("latitude", row.get("latitude"), "longitude", row.get("longitude"), "radiusMeters", 2000));
        return post;
    }

    private static Map<String, Object> adminPost(Map<String, Object> row) {
        var post = publicPost(row);
        post.put("published", row.get("published_at") != null);
        post.put("version", row.get("version"));
        return post;
    }
}
