import { redirect } from "next/navigation";
import { ApiError, errorMessage, readApi } from "@/lib/api";
import { getConfig } from "@/lib/config";
import { browseListingSchema, pageSchema, type BrowseListingPage } from "@/lib/contracts";
import {
  parseSearch,
  searchFormKey,
  searchFormQuery,
  searchParamsObject,
} from "@/lib/search";
import { Pagination } from "./common";
import { ExternalListingCard, ListingCard } from "./listing-card";
import { SearchListing, SearchView } from "./search-view";

export type SearchPageProps = {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};

export async function SearchPage({ searchParams }: SearchPageProps) {
  const config = getConfig();
  const path = "/";
  const raw = searchParamsObject(await searchParams);
  const native =
    raw.getAll(searchFormKey).length === 1 && raw.get(searchFormKey) === "1";
  const input = native ? searchFormQuery(raw) : raw;
  let query: URLSearchParams;
  try {
    query = parseSearch(input);
  } catch (error) {
    return (
      <SearchView
        result={null}
        query={input.toString()}
        error={
          error instanceof Error ? error.message : "Check your search link."
        }
      />
    );
  }
  if (native) redirect(`${path}?${query}`);

  let result: BrowseListingPage | null = null;
  let message: string | undefined;
  try {
    const search = (suffix = "") => readApi(config.apiOrigin, `/api/v1/listings/search?${query}${suffix}`,
      pageSchema(browseListingSchema), { credentials: "omit" });
    result = await search("&includeExternal=true").catch((error: unknown) => {
      if (error instanceof ApiError && error.status === 400) return search();
      throw error;
    });
  } catch (error) {
    message = errorMessage(error);
  }
  const mapListings = result?.items.map(({ id, publicLocation }) => ({
    id,
    publicLocation,
  }));
  function href(page: number) {
    const params = new URLSearchParams(query);
    params.set("page", String(page));
    return `${path}?${params}`;
  }
  return (
    <SearchView
      result={
        result && {
          totalElements: result.totalElements,
          mapListings: mapListings ?? [],
        }
      }
      query={query.toString()}
      error={message}
      pagination={result && <Pagination {...result} href={href} />}
    >
      {result?.items.map((listing) => (
        <SearchListing key={listing.id} id={listing.id}>
          {"source" in listing ? <ExternalListingCard listing={listing} /> : <ListingCard listing={listing} />}
        </SearchListing>
      ))}
    </SearchView>
  );
}
