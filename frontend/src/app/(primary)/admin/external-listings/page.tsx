import { AdminExternalListings } from "@/components/admin-external-listings";

export const metadata = {
  title: "External listings",
  robots: { index: false, follow: false },
};

export default function Page() {
  return <AdminExternalListings />;
}
