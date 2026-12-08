import type { Metadata } from "next";
import { cache } from "react";
import { notFound } from "next/navigation";
import { ApiError, readApi } from "@/lib/api";
import { getConfig } from "@/lib/config";
import { listingSchema, uuid } from "@/lib/contracts";
import { listingJsonLd, serializeJsonLd } from "@/lib/seo";
import { Detail } from "./detail";

type ListingProps = { params: Promise<{ id: string }> };

const readListing = cache(async (id: string) => {
  if (!uuid.safeParse(id).success) notFound();
  try {
    return await readApi(
      getConfig().apiOrigin,
      `/api/v1/listings/${id}`,
      listingSchema,
      { credentials: "omit" },
    );
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) notFound();
    throw error;
  }
});

export async function listingMetadata({
  params,
}: ListingProps): Promise<Metadata> {
  const { id } = await params;
  const listing = await readListing(id);
  const { basePath } = getConfig();
  const title = `${listing.title} in ${listing.locality}, ${listing.city}`;
  const description = listing.description
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, 160);
  const url = `${basePath}/listings/${listing.id}`;
  return {
    title,
    description,
    alternates: { canonical: url },
    openGraph: {
      type: "article",
      title,
      description,
      url,
    },
    twitter: {
      card: "summary",
      title,
      description,
    },
  };
}

export async function ListingPage({ params }: ListingProps) {
  const { id } = await params;
  const listing = await readListing(id);
  const config = getConfig();
  return (
    <>
      {config.mode === "PRIMARY" && (
        <script
          type="application/ld+json"
          dangerouslySetInnerHTML={{
            __html: serializeJsonLd(
              listingJsonLd(listing, config.siteOrigin, config.basePath),
            ),
          }}
        />
      )}
      <Detail listing={listing} basePath={config.basePath} />
    </>
  );
}
