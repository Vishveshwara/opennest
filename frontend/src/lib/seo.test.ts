import { afterEach, expect, it, vi } from "vitest";
import type { Listing } from "./contracts";
import {
  buildRobots,
  buildSitemap,
  listingJsonLd,
  serializeJsonLd,
  websiteJsonLd,
} from "./seo";

const sampleFlat: Listing = {
  id: "11111111-1111-4111-8111-111111111111",
  ownerId: "22222222-2222-4222-8222-222222222222",
  title: "Sunlit 2BHK Flat",
  description: "Spacious flat near metro station.",
  status: "ACTIVE",
  category: "FLAT",
  flatRentalMode: "ENTIRE_FLAT",
  rentBasis: "PER_PROPERTY",
  bedrooms: 2,
  wholeFlatAvailable: true,
  maxOccupants: 4,
  maleRoomsAvailable: null,
  femaleRoomsAvailable: null,
  sharedRoomsAvailable: null,
  totalRoomsAvailable: null,
  maxSharingPerRoom: null,
  city: "Bengaluru",
  locality: "Indiranagar",
  monthlyRent: 28000,
  securityDeposit: 56000,
  currency: "INR",
  rentPeriod: "MONTH",
  hasWifi: true,
  hasGym: false,
  hasSwimmingPool: false,
  createdAt: "2026-11-01T10:00:00Z",
  updatedAt: "2026-11-15T12:00:00Z",
  owner: {
    fullName: "Asha Rao",
    averageRating: null,
    reviewCount: 0,
    brokerReportCount: 0,
    trustBadge: "STANDARD",
  },
  images: [],
  publicLocation: {
    latitude: 12.97,
    longitude: 77.63,
    radiusMeters: 2000,
  },
};

afterEach(() => {
  vi.restoreAllMocks();
});

it("builds PRIMARY robots rules with sitemap and private disallows", () => {
  expect(
    buildRobots({ mode: "PRIMARY", siteOrigin: "https://open-nest.space" }),
  ).toEqual({
    rules: {
      userAgent: "*",
      allow: "/",
      disallow: [
        "/login",
        "/account",
        "/my-listings",
        "/recruiter-sandbox",
        "/api/",
      ],
    },
    sitemap: "https://open-nest.space/sitemap.xml",
  });
});

it("disallows all crawling in SANDBOX mode", () => {
  expect(
    buildRobots({ mode: "SANDBOX", siteOrigin: "http://localhost:3001" }),
  ).toEqual({
    rules: {
      userAgent: "*",
      disallow: "/",
    },
  });
});

it("returns an empty sitemap in SANDBOX mode", async () => {
  const fetchSpy = vi.spyOn(globalThis, "fetch");
  const result = await buildSitemap({
    mode: "SANDBOX",
    siteOrigin: "http://localhost:3001",
    apiOrigin: "http://localhost:8081",
  });
  expect(result).toEqual([]);
  expect(fetchSpy).not.toHaveBeenCalled();
});

it("builds sitemap from paginated public active listings", async () => {
  const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
    new Response(
      JSON.stringify({
        items: [sampleFlat],
        page: 0,
        size: 50,
        totalElements: 1,
        totalPages: 1,
        hasNext: false,
        hasPrevious: false,
        sort: "NEWEST",
      }),
      { status: 200, headers: { "Content-Type": "application/json" } },
    ),
  );
  const result = await buildSitemap({
    mode: "PRIMARY",
    siteOrigin: "https://open-nest.space",
    apiOrigin: "https://api.open-nest.space",
  });
  expect(fetchMock).toHaveBeenCalledTimes(1);
  expect(result).toEqual([
    {
      url: "https://open-nest.space/",
      changeFrequency: "daily",
      priority: 1,
    },
    {
      url: "https://open-nest.space/listings/11111111-1111-4111-8111-111111111111",
      lastModified: new Date("2026-11-15T12:00:00Z"),
      changeFrequency: "daily",
      priority: 0.8,
    },
  ]);
});

it("falls back to the homepage in sitemap when the API is unavailable", async () => {
  vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new Error("offline"));
  const result = await buildSitemap({
    mode: "PRIMARY",
    siteOrigin: "https://open-nest.space",
    apiOrigin: "https://api.open-nest.space",
  });
  expect(result).toEqual([
    {
      url: "https://open-nest.space/",
      changeFrequency: "daily",
      priority: 1,
    },
  ]);
});

it("escapes < characters in serialized JSON-LD", () => {
  const serialized = serializeJsonLd({ name: "</script><script>alert(1)" });
  expect(serialized).not.toContain("<");
  expect(serialized).toContain("\\u003c");
});

it("builds WebSite JSON-LD for OpenNest", () => {
  const data = websiteJsonLd("https://open-nest.space");
  expect(data["@type"]).toBe("WebSite");
  expect(data.name).toBe("OpenNest");
  expect(data.url).toBe("https://open-nest.space/");
});

it("builds Apartment JSON-LD as a lease offer without aggregateRating", () => {
  const data = listingJsonLd(sampleFlat, "https://open-nest.space");
  expect(data["@type"]).toBe("Apartment");
  expect(data.aggregateRating).toBeUndefined();
  expect(data.offers).toEqual({
    "@type": "Offer",
    businessFunction: "http://purl.org/goodrelations/v1#LeaseOut",
    price: 28000,
    priceCurrency: "INR",
    priceSpecification: {
      "@type": "UnitPriceSpecification",
      price: 28000,
      priceCurrency: "INR",
      unitText: "per property per month",
      billingDuration: 1,
      unitCode: "MON",
    },
    availability: "https://schema.org/InStock",
  });
});

it("builds Hostel JSON-LD with per-person pricing and no owner-level aggregateRating", () => {
  const pg: Listing = {
    ...sampleFlat,
    category: "PG_HOSTEL",
    flatRentalMode: null,
    rentBasis: "PER_PERSON",
    bedrooms: null,
    wholeFlatAvailable: null,
    maxOccupants: null,
    maleRoomsAvailable: 2,
    femaleRoomsAvailable: 1,
    sharedRoomsAvailable: 1,
    totalRoomsAvailable: 4,
    maxSharingPerRoom: 2,
    status: "FULL_OCCUPIED",
    owner: {
      ...sampleFlat.owner,
      averageRating: 4.6,
      reviewCount: 5,
      trustBadge: "TOP_RATED",
    },
  };
  const data = listingJsonLd(pg, "https://open-nest.space");
  expect(data["@type"]).toBe("Hostel");
  expect(data.aggregateRating).toBeUndefined();
  expect(data.offers).toMatchObject({
    businessFunction: "http://purl.org/goodrelations/v1#LeaseOut",
    price: 28000,
    priceCurrency: "INR",
    priceSpecification: {
      "@type": "UnitPriceSpecification",
      price: 28000,
      priceCurrency: "INR",
      unitText: "per person per month",
      billingDuration: 1,
      unitCode: "MON",
    },
    availability: "https://schema.org/OutOfStock",
  });
});

it("builds Apartment JSON-LD with per-room pricing for FLAT ROOM listings", () => {
  const room: Listing = {
    ...sampleFlat,
    flatRentalMode: "ROOM",
    rentBasis: "PER_ROOM",
    wholeFlatAvailable: null,
    maxOccupants: null,
    maleRoomsAvailable: 1,
    femaleRoomsAvailable: 0,
    sharedRoomsAvailable: 0,
    totalRoomsAvailable: 1,
    maxSharingPerRoom: 1,
  };
  const data = listingJsonLd(room, "https://open-nest.space");
  expect(data["@type"]).toBe("Apartment");
  expect(data.offers).toMatchObject({
    businessFunction: "http://purl.org/goodrelations/v1#LeaseOut",
    priceSpecification: {
      "@type": "UnitPriceSpecification",
      price: 28000,
      priceCurrency: "INR",
      unitText: "per room per month",
      billingDuration: 1,
      unitCode: "MON",
    },
  });
});
