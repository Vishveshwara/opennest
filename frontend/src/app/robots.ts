import type { MetadataRoute } from "next";
import { getConfig } from "@/lib/config";
import { buildRobots } from "@/lib/seo";

export const dynamic = "force-dynamic";

export default function robots(): MetadataRoute.Robots {
  return buildRobots(getConfig());
}
