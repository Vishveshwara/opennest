package in.opennest.listing.internal;

import java.math.BigDecimal;
import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

record ExternalListingPost(String sourceKey, String sourceUrl, String title, String note, String city, String locality,
                           String category, String flatRentalMode, BigDecimal latitude, BigDecimal longitude,
                           Integer monthlyRent, Integer bedrooms, Boolean wifi, Boolean gym, Boolean pool) {
    private static final Pattern SOURCE_PATH = Pattern.compile("/(rent|paying-guests)/([1-9][0-9]{0,18})(?:-[a-zA-Z0-9_-]+)?/?");

    static ExternalListingPost parse(JsonNode body) {
        var category = ListingInput.enumeration(body, "category", ListingInput.Category.class);
        boolean flat = category == ListingInput.Category.FLAT;
        ListingInput.require(flat || !ListingInput.present(body, "bedrooms"));
        ListingInput.require(ListingInput.present(body, "flatRentalMode") == flat);
        var mode = flat ? ListingInput.enumeration(body, "flatRentalMode", ListingInput.FlatMode.class).name() : null;
        URI url;
        try { url = URI.create(ListingInput.text(body, "sourceUrl", 2048)); }
        catch (IllegalArgumentException failure) { throw ListingInput.invalid(); }
        String host = url.getHost();
        ListingInput.require("https".equalsIgnoreCase(url.getScheme()) && host != null
                && (host.equalsIgnoreCase("housing.com") || host.equalsIgnoreCase("www.housing.com"))
                && url.getRawUserInfo() == null && url.getPort() == -1 && url.getRawPath() != null);
        var path = SOURCE_PATH.matcher(url.getRawPath());
        ListingInput.require(path.matches() && path.group(1).equals(flat ? "rent" : "paying-guests"));
        var note = body.get("note");
        ListingInput.require(note != null && note.isString() && note.asString().length() <= 1000 && note.asString().indexOf('\0') < 0);
        return new ExternalListingPost(path.group(1) + "/" + path.group(2),
                "https://housing.com" + url.getRawPath().replaceFirst("/$", ""),
                ListingInput.text(body, "title", 160), note.asString().strip(),
                ListingInput.normalized(ListingInput.text(body, "city", 120)),
                ListingInput.normalized(ListingInput.text(body, "locality", 120)), category.name(), mode,
                area(body, "latitude", "6.5", "37.5"), area(body, "longitude", "68", "97.5"),
                ListingInput.present(body, "monthlyRent") ? ListingInput.integer(body, "monthlyRent", 1, Integer.MAX_VALUE) : null,
                ListingInput.present(body, "bedrooms") ? ListingInput.integer(body, "bedrooms", 0, Integer.MAX_VALUE) : null,
                amenity(body, "hasWifi"), amenity(body, "hasGym"), amenity(body, "hasSwimmingPool"));
    }

    private static Boolean amenity(JsonNode body, String name) {
        return ListingInput.present(body, name) ? ListingInput.bool(body, name) : null;
    }

    static Set<String> fields(boolean update) {
        var fields = new java.util.HashSet<>(Set.of("sourceUrl", "title", "note", "city", "locality", "category",
                "flatRentalMode", "latitude", "longitude", "monthlyRent", "bedrooms", "hasWifi", "hasGym", "hasSwimmingPool"));
        if (update) fields.add("version");
        return fields;
    }

    private static BigDecimal area(JsonNode body, String name, String min, String max) {
        return ListingStore.coarsenedCoordinate(ListingInput.coordinate(body, name, min, max))
                .min(new BigDecimal(max).subtract(new BigDecimal("0.01")));
    }

    @Override public String toString() { return "ExternalListingPost[redacted]"; }
}
