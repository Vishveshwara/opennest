import type { MetadataRoute } from "next";
import { readApi } from "./api";
import type { AppConfig } from "./config";
import { listingSchema, pageSchema, type Listing } from "./contracts";

export const SITE_NAME = "OpenNest";
export const SITE_TITLE = "OpenNest | Find your next place";
export const SITE_DESCRIPTION =
  "Find flats, rooms, and PG accommodation across India. Connect directly with owners on OpenNest.";

export function serializeJsonLd(data: Record<string, unknown>): string {
  return JSON.stringify(data).replace(/</g, "\\u003c");
}

export function websiteJsonLd(siteOrigin: string): Record<string, unknown> {
  const homeUrl = new URL("/", siteOrigin).toString();
  return {
    "@context": "https://schema.org",
    "@type": "WebSite",
    name: SITE_NAME,
    url: homeUrl,
    description: SITE_DESCRIPTION,
    potentialAction: {
      "@type": "SearchAction",
      target: `${homeUrl}?city={search_term_string}`,
      "query-input": "required name=search_term_string",
    },
  };
}

const rentBasisUnit: Record<Listing["rentBasis"], string> = {
  PER_PERSON: "per person per month",
  PER_PROPERTY: "per property per month",
  PER_ROOM: "per room per month",
};

export function listingJsonLd(
  listing: Listing,
  siteOrigin: string,
  basePath = "",
): Record<string, unknown> {
  return {
    "@context": "https://schema.org",
    "@type": listing.category === "PG_HOSTEL" ? "Hostel" : "Apartment",
    name: listing.title,
    description: listing.description,
    url: new URL(`${basePath}/listings/${listing.id}`, siteOrigin).toString(),
    address: {
      "@type": "PostalAddress",
      addressLocality: listing.locality,
      addressRegion: listing.city,
      addressCountry: "IN",
    },
    offers: {
      "@type": "Offer",
      businessFunction: "http://purl.org/goodrelations/v1#LeaseOut",
      price: listing.monthlyRent,
      priceCurrency: listing.currency,
      priceSpecification: {
        "@type": "UnitPriceSpecification",
        price: listing.monthlyRent,
        priceCurrency: listing.currency,
        unitText: rentBasisUnit[listing.rentBasis],
        billingDuration: 1,
        unitCode: "MON",
      },
      availability:
        listing.status === "ACTIVE"
          ? "https://schema.org/InStock"
          : "https://schema.org/OutOfStock",
    },
  };
}

export function buildRobots(
  config: Pick<AppConfig, "mode" | "siteOrigin">,
): MetadataRoute.Robots {
  if (config.mode === "SANDBOX") {
    return {
      rules: {
        userAgent: "*",
        disallow: "/",
      },
    };
  }
  return {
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
    sitemap: new URL("/sitemap.xml", config.siteOrigin).toString(),
  };
}

export async function buildSitemap(
  config: Pick<AppConfig, "mode" | "siteOrigin" | "apiOrigin">,
  maxPages = 20,
): Promise<MetadataRoute.Sitemap> {
  if (config.mode === "SANDBOX") return [];
  const entries: MetadataRoute.Sitemap = [
    {
      url: new URL("/", config.siteOrigin).toString(),
      changeFrequency: "daily",
      priority: 1,
    },
  ];
  try {
    for (let page = 0; page < maxPages; page++) {
      const result = await readApi(
        config.apiOrigin,
        `/api/v1/listings/search?status=ACTIVE&sort=NEWEST&size=50&page=${page}`,
        pageSchema(listingSchema),
        { credentials: "omit" },
      );
      for (const item of result.items) {
        entries.push({
          url: new URL(`/listings/${item.id}`, config.siteOrigin).toString(),
          lastModified: new Date(item.updatedAt),
          changeFrequency: "daily",
          priority: 0.8,
        });
      }
      if (!result.hasNext) break;
    }
  } catch {
    return entries;
  }
  return entries;
}
