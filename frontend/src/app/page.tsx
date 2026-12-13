import type { Metadata } from "next";
import { SearchPage, type SearchPageProps } from "@/components/search-page";

export const metadata: Metadata = {
  alternates: { canonical: "/" },
};

export default function Page(props: SearchPageProps) {
  return <SearchPage {...props} />;
}
