import Link from "next/link";
import { ArrowUpRight, BedDouble, Building2, Dumbbell, MapPin, Users, Waves, Wifi } from "lucide-react";
import type { ExternalListing, Listing } from "@/lib/contracts";
import { TrustBadge, capacityLabel, modeLabel, rentLabel } from "./common";
import { ListingPhotos } from "./listing-photos";
import { Button } from "./ui/button";

export function ExternalListingCard({ listing }: { listing: ExternalListing }) {
  const category = listing.category === "PG_HOSTEL" ? "PG / Hostel"
    : listing.flatRentalMode === "ROOM" ? "Room in a flat" : "Whole flat";
  return (
    <>
      <div className="listing-placeholder external-cover">
        <div className="external-symbol" aria-hidden>
          <Building2 size={48} strokeWidth={1.4} />
          <ArrowUpRight size={24} />
        </div>
        <span>External listing · Housing.com</span>
      </div>
      <div className="listing-body">
        <div className="card-location">
          <MapPin size={13} aria-hidden />
          {listing.locality}, {listing.city}
        </div>
        <h3>{listing.title}</h3>
        <div className="listing-specs">
          <span>{category}</span>
          <Bedrooms listing={listing} />
          <Amenities listing={listing} />
        </div>
        {listing.note && <p>{listing.note}</p>}
        {listing.monthlyRent !== null && <div className="card-price">{rentLabel(listing)}</div>}
        <Button asChild variant="outline">
          <a href={listing.sourceUrl} rel="noreferrer">View on Housing.com <ArrowUpRight aria-hidden /></a>
        </Button>
      </div>
    </>
  );
}

function Bedrooms({ listing }: { listing: Listing | ExternalListing }) {
  if (listing.bedrooms === null) return null;
  return (
    <span>
      <BedDouble size={15} aria-hidden />
      {listing.bedrooms === 0 ? "Studio" : `${listing.bedrooms} BHK`}
    </span>
  );
}

function Amenities({ listing }: { listing: Listing | ExternalListing }) {
  if (!listing.hasWifi && !listing.hasGym && !listing.hasSwimmingPool) return null;
  return (
    <span className="amenity-icons">
      {listing.hasWifi && <Wifi aria-label="Wi-Fi" size={16} />}
      {listing.hasGym && <Dumbbell aria-label="Gym" size={16} />}
      {listing.hasSwimmingPool && <Waves aria-label="Swimming pool" size={16} />}
    </span>
  );
}

export function ListingCard({
  listing,
}: {
  listing: Listing;
}) {
  const href = `/listings/${listing.id}`;
  return (
    <>
      <div className="listing-cover">
        <ListingPhotos
          id={listing.id}
          title={listing.title}
          images={listing.images}
          coverHref={href}
        />
        <span className="photo-badge">{modeLabel(listing)}</span>
        {listing.status === "FULL_OCCUPIED" && (
          <span className="occupied-badge">Fully occupied</span>
        )}
      </div>
      <div className="listing-body">
        <div className="card-location">
          <MapPin size={13} aria-hidden />
          {listing.locality}, {listing.city}
        </div>
        <h3>
          <Link href={href}>{listing.title}</Link>
        </h3>
        <div className="listing-specs">
          <Bedrooms listing={listing} />
          <span>
            <Users size={15} aria-hidden />
            {capacityLabel(listing)}
          </span>
        </div>
        <p className="vacancy">
          {listing.flatRentalMode === "ENTIRE_FLAT"
            ? listing.wholeFlatAvailable
              ? "Whole flat available"
              : "Whole flat occupied"
            : `${listing.totalRoomsAvailable} rooms available`}
        </p>
        <div className="card-price">{rentLabel(listing)}</div>
        <div className="card-bottom">
          <TrustBadge value={listing.owner.trustBadge} />
          <Amenities listing={listing} />
        </div>
      </div>
    </>
  );
}
