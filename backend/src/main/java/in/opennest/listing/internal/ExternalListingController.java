package in.opennest.listing.internal;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/admin/external-listings")
@ConditionalOnProperty(name = "opennest.identity.sessions-enabled", havingValue = "true")
class ExternalListingController {
    private final ExternalListingStore external;
    private final ListingStore listings;

    ExternalListingController(ExternalListingStore external, ListingStore listings) {
        this.external = external;
        this.listings = listings;
    }

    @GetMapping ResponseEntity<Map<String, Object>> list(@RequestParam MultiValueMap<String, String> query) {
        ListingInput.require(!query.containsKey("status"));
        var page = ListingSearch.parse(query, true);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(listings.read(() -> external.page(page, listings)));
    }

    @GetMapping("/{id}") ResponseEntity<Map<String, Object>> find(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(external.find(id));
    }

    @PostMapping ResponseEntity<Map<String, Object>> create(@RequestBody JsonNode body) {
        ListingInput.fields(body, ExternalListingPost.fields(false));
        var post = ExternalListingPost.parse(body);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(external.create(post));
    }

    @PatchMapping("/{id}") ResponseEntity<Map<String, Object>> update(@PathVariable UUID id, @RequestBody JsonNode body) {
        ListingInput.fields(body, ExternalListingPost.fields(true));
        var post = ExternalListingPost.parse(body);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(external.update(id, post, ListingInput.version(body)));
    }

    @PatchMapping("/{id}/publication") ResponseEntity<Map<String, Object>> publication(@PathVariable UUID id, @RequestBody JsonNode body) {
        ListingInput.fields(body, Set.of("version", "published"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(external.publication(id, ListingInput.version(body), ListingInput.bool(body, "published")));
    }
}
