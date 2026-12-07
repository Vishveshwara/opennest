import type { MetadataRoute } from "next";
import { getConfig } from "@/lib/config";
import { buildSitemap } from "@/lib/seo";

export const dynamic = "force-dynamic";

export default function sitemap(): Promise<MetadataRoute.Sitemap> {
  return buildSitemap(getConfig());
}
