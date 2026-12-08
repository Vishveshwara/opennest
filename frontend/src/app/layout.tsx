import type { Metadata } from "next";
import { getConfig } from "@/lib/config";
import {
  SITE_DESCRIPTION,
  SITE_NAME,
  SITE_TITLE,
  serializeJsonLd,
  websiteJsonLd,
} from "@/lib/seo";
import { SessionProvider } from "@/components/session";
import { Shell } from "@/components/shell";
import "./globals.css";

export const dynamic = "force-dynamic";

export function generateMetadata(): Metadata {
  const { mode, siteOrigin } = getConfig();
  return {
    metadataBase: new URL(siteOrigin),
    title: {
      default: SITE_TITLE,
      template: "%s | OpenNest",
    },
    description: SITE_DESCRIPTION,
    applicationName: SITE_NAME,
    keywords: [
      "OpenNest",
      "flats for rent",
      "PG accommodation",
      "rooms for rent",
      "zero brokerage",
      "direct owner",
      "India",
    ],
    openGraph: {
      type: "website",
      siteName: SITE_NAME,
      title: SITE_TITLE,
      description: SITE_DESCRIPTION,
      locale: "en_IN",
      url: "/",
    },
    twitter: {
      card: "summary",
      title: SITE_TITLE,
      description: SITE_DESCRIPTION,
    },
    robots:
      mode === "SANDBOX"
        ? { index: false, follow: false }
        : {
            index: true,
            follow: true,
            googleBot: { index: true, follow: true },
          },
  };
}

export default function RootLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  const config = getConfig();
  return (
    <html lang="en" suppressHydrationWarning>
      <body>
        {config.mode === "PRIMARY" && (
          <script
            type="application/ld+json"
            dangerouslySetInnerHTML={{
              __html: serializeJsonLd(websiteJsonLd(config.siteOrigin)),
            }}
          />
        )}
        <SessionProvider config={config}>
          <Shell>{children}</Shell>
        </SessionProvider>
      </body>
    </html>
  );
}
