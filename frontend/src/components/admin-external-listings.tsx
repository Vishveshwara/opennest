"use client";

import dynamic from "next/dynamic";
import { useCallback, useEffect, useState, type FormEvent } from "react";
import { ApiError, errorMessage } from "@/lib/api";
import { adminExternalListingSchema, pageSchema, type AdminExternalListing } from "@/lib/contracts";
import { AuthGate } from "./auth";
import { Notice, rentLabel } from "./common";
import { useSession } from "./session";
import { Button } from "./ui/button";

const AreaMap = dynamic(() => import("./area-map"), {
  loading: () => <p role="status">Loading map…</p>,
});
const endpoint = "/api/v1/admin/external-listings";
const adminPageSchema = pageSchema(adminExternalListingSchema);
type AdminPage = ReturnType<typeof adminPageSchema.parse>;
const amenities = [
  ["hasWifi", "Wi-Fi"],
  ["hasGym", "Gym"],
  ["hasSwimmingPool", "Swimming pool"],
] as const;

function amenityValue(value: FormDataEntryValue | null) {
  return value === "true" ? true : value === "false" ? false : null;
}

export function AdminExternalListings() {
  const { account } = useSession();
  return (
    <div className="container section">
      <h1>External listings</h1>
      <AuthGate>
        {account?.isAdmin ? <ExternalListingsManager /> : <Notice error>Site administrator access is required.</Notice>}
      </AuthGate>
    </div>
  );
}

function ExternalListingsManager() {
  const { api } = useSession();
  const [page, setPage] = useState(0);
  const [revision, setRevision] = useState(0);
  const [list, setList] = useState<AdminPage | null>(null);
  const [listError, setListError] = useState("");
  const [selected, setSelected] = useState<AdminExternalListing | null>(null);
  const [editor, setEditor] = useState<{ initial: AdminExternalListing | null; revision: number } | null>(null);
  const [saving, setSaving] = useState(false);
  const [saveConflict, setSaveConflict] = useState(false);
  const [reviewCurrent, setReviewCurrent] = useState(false);
  const [notice, setNotice] = useState("");
  const [failure, setFailure] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    void api.request(`${endpoint}?page=${page}`, adminPageSchema, "GET", undefined, controller.signal)
      .then((value) => {
        if (controller.signal.aborted) return;
        setList(value);
        setListError("");
      })
      .catch((error: unknown) => {
        if (!controller.signal.aborted) setListError(errorMessage(error));
      });
    return () => controller.abort();
  }, [api, page, revision]);

  function resetEditor(post: AdminExternalListing | null) {
    setSelected(post);
    setEditor((current) => ({ initial: post, revision: (current?.revision ?? 0) + 1 }));
    setSaveConflict(false);
    setReviewCurrent(false);
  }

  function choose(post: AdminExternalListing | null) {
    resetEditor(post);
    setNotice("");
    setFailure("");
  }

  function updateListRow(post: AdminExternalListing) {
    setList((current) => current && ({
      ...current, items: current.items.map((item) => item.id === post.id ? post : item),
    }));
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saveConflict) return;
    const form = new FormData(event.currentTarget);
    const kind = String(form.get("kind"));
    const draft = {
      sourceUrl: String(form.get("sourceUrl")).trim(), title: String(form.get("title")).trim(),
      note: String(form.get("note")).trim(), city: String(form.get("city")).trim(), locality: String(form.get("locality")).trim(),
      category: kind === "PG_HOSTEL" ? "PG_HOSTEL" : "FLAT", flatRentalMode: kind === "PG_HOSTEL" ? null : kind,
      monthlyRent: form.get("monthlyRent") ? Number(form.get("monthlyRent")) : null,
      bedrooms: kind !== "PG_HOSTEL" && form.get("bedrooms") ? Number(form.get("bedrooms")) : null,
      hasWifi: amenityValue(form.get("hasWifi")), hasGym: amenityValue(form.get("hasGym")),
      hasSwimmingPool: amenityValue(form.get("hasSwimmingPool")),
      latitude: Number(form.get("latitude")), longitude: Number(form.get("longitude")),
    };
    setSaving(true);
    setFailure("");
    setNotice("");
    try {
      const saved = await api.request(
        selected ? `${endpoint}/${selected.id}` : endpoint, adminExternalListingSchema, selected ? "PATCH" : "POST",
        selected ? { ...draft, version: selected.version } : draft,
      );
      setNotice(!selected ? "Draft saved. You can publish it when it is ready."
        : saved.published ? "Listing is visible on the homepage and map." : "Listing is saved as a draft.");
      if (!selected) setPage(0);
      resetEditor(saved);
      updateListRow(saved);
      setRevision((value) => value + 1);
    } catch (error) {
      if (selected && error instanceof ApiError && error.status === 409) {
        setSaveConflict(true);
        setReviewCurrent(false);
        setFailure("This draft conflicts with a saved listing. Load the current post to review before saving again.");
      } else {
        setFailure(error instanceof ApiError && error.status === 400
          ? "Check that the Housing.com URL is for an individual listing, matches the rental type, and that the map coordinates are valid."
          : errorMessage(error));
      }
    } finally {
      setSaving(false);
    }
  }

  async function loadCurrentPost() {
    if (!selected) return;
    setSaving(true);
    setFailure("");
    setNotice("");
    try {
      const current = await api.request(`${endpoint}/${selected.id}`, adminExternalListingSchema);
      setSelected(current);
      updateListRow(current);
      setSaveConflict(false);
      setReviewCurrent(true);
      setNotice(current.version === selected.version
        ? "The saved version is unchanged. Check whether another post uses this Housing.com link."
        : "Review the current post alongside your draft before saving again.");
    } catch (error) {
      setFailure(errorMessage(error));
    } finally {
      setSaving(false);
    }
  }

  async function changePublication(post: AdminExternalListing) {
    setSaving(true);
    setFailure("");
    setNotice("");
    try {
      const saved = await api.request(`${endpoint}/${post.id}/publication`, adminExternalListingSchema, "PATCH", {
        version: post.version, published: !post.published,
      });
      if (selected?.id === saved.id) {
        if (selected.version === post.version && !saveConflict) {
          setSelected(saved);
        } else {
          setSaveConflict(true);
          setReviewCurrent(false);
        }
      }
      updateListRow(saved);
      setNotice(saved.published ? "Listing is visible on the homepage and map." : "Listing unpublished.");
      setRevision((value) => value + 1);
    } catch (error) {
      setFailure(errorMessage(error));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="stack">
      <div><Button onClick={() => choose(null)} disabled={saving || (editor !== null && !selected)}>Add listing</Button></div>
      {notice && <div role="status"><Notice>{notice}</Notice></div>}
      {failure && <Notice error>{failure}</Notice>}
      {saveConflict && (
        <div><Button type="button" variant="outline" onClick={loadCurrentPost} disabled={saving}>Load current post</Button></div>
      )}
      {editor && (
        <div className={reviewCurrent ? "owner-management" : undefined}>
          <ExternalListingForm key={editor.revision} post={editor.initial} saving={saving} saveBlocked={saveConflict} save={save} />
          {reviewCurrent && selected && <CurrentPost post={selected} />}
        </div>
      )}
      <section className="panel" aria-label="Saved external listings">
        <h2>Saved listings</h2>
        {listError && (
          <Notice error>{listError} <Button variant="outline" onClick={() => setRevision((value) => value + 1)}>Retry</Button></Notice>
        )}
        {!list && !listError && <p role="status">Loading listings…</p>}
        {list?.items.length === 0 && <p>No external listings on this page.</p>}
        {list?.items.map((post) => (
          <div key={post.id} className="listing-body">
            <h3>{post.title}</h3>
            <p>{post.locality}, {post.city} · {post.published ? "Published" : "Draft"}</p>
            <div className="actions">
              <Button type="button" variant="outline" onClick={() => choose(post)} disabled={saving}>Edit listing</Button>
              <Button type="button" variant="outline" onClick={() => changePublication(post)} disabled={saving}>
                {post.published ? "Unpublish" : "Publish draft"}
              </Button>
            </div>
          </div>
        ))}
        {list && (list.hasPrevious || list.hasNext) && (
          <div className="actions">
            <Button variant="outline" disabled={saving || !list.hasPrevious} onClick={() => setPage((value) => value - 1)}>Previous page</Button>
            <Button variant="outline" disabled={saving || !list.hasNext || (page + 1) * list.size > 10000} onClick={() => setPage((value) => value + 1)}>Next page</Button>
          </div>
        )}
      </section>
    </div>
  );
}

function CurrentPost({ post }: { post: AdminExternalListing }) {
  const rentalType = post.category === "PG_HOSTEL" ? "PG / Hostel" : post.flatRentalMode === "ROOM" ? "Room in a flat" : "Whole flat";
  const details = [
    ["Headline", post.title], ["Housing.com listing URL", post.sourceUrl], ["Rental type", rentalType],
    ["Rent", rentLabel(post)], ["Bedrooms / BHK", post.category === "PG_HOSTEL" ? "Not applicable" : post.bedrooms ?? "Unknown"],
    ...amenities.map(([key, label]) => [label, post[key] === null ? "Unknown" : post[key] ? "Yes" : "No"]),
    ["City", post.city], ["Locality", post.locality], ["Note", post.note || "No note"],
    ["Approximate latitude", post.publicLocation.latitude], ["Approximate longitude", post.publicLocation.longitude],
    ["Visibility", post.published ? "Published" : "Draft"],
  ];
  return (
    <aside className="panel" aria-label="Current saved post">
      <h2>Current saved post</h2>
      <dl className="detail-list">
        {details.map(([label, value]) => (
          <div key={label}><dt>{label}</dt><dd className="break-words">{value}</dd></div>
        ))}
      </dl>
    </aside>
  );
}

function ExternalListingForm({ post, saving, saveBlocked, save }: {
  post: AdminExternalListing | null;
  saving: boolean;
  saveBlocked: boolean;
  save: (event: FormEvent<HTMLFormElement>) => void;
}) {
  const [kind, setKind] = useState<string>(post ? post.flatRentalMode ?? "PG_HOSTEL" : "ENTIRE_FLAT");
  const rentUnit = kind === "PG_HOSTEL" ? "person" : kind === "ROOM" ? "room" : "property";
  const [latitude, setLatitude] = useState(post ? String(post.publicLocation.latitude) : "");
  const [longitude, setLongitude] = useState(post ? String(post.publicLocation.longitude) : "");
  const [mapOpen, setMapOpen] = useState(false);
  const setPoint = useCallback((point: { latitude: number; longitude: number }) => {
    setLatitude(String(point.latitude));
    setLongitude(String(point.longitude));
  }, []);
  const lat = Number(latitude), lng = Number(longitude);
  const point = lat >= 6.5 && lat <= 37.5 && lng >= 68 && lng <= 97.5 ? { latitude: lat, longitude: lng } : undefined;
  return (
    <form onSubmit={save} className="panel stack">
      <h2>{post ? `Edit ${post.title}` : "Add a Housing.com listing"}</h2>
      <fieldset disabled={saving} className="form-grid">
        <label className="field field-wide">
          Housing.com listing URL
          <input name="sourceUrl" type="url" maxLength={2048} required defaultValue={post?.sourceUrl} />
        </label>
        <label className="field">
          Headline
          <input name="title" maxLength={160} required defaultValue={post?.title} />
        </label>
        <label className="field">
          Rental type
          <select name="kind" value={kind} onChange={(event) => setKind(event.target.value)}>
            <option value="ENTIRE_FLAT">Whole flat</option>
            <option value="ROOM">Room in a flat</option>
            <option value="PG_HOSTEL">PG / Hostel</option>
          </select>
        </label>
        <label className="field">
          City
          <input name="city" maxLength={120} required defaultValue={post?.city} />
        </label>
        <label className="field">
          Locality
          <input name="locality" maxLength={120} required defaultValue={post?.locality} />
        </label>
        <label className="field">
          Monthly rent in INR per {rentUnit} (optional)
          <input name="monthlyRent" type="number" min="1" max="2147483647" defaultValue={post?.monthlyRent ?? ""} />
        </label>
        {kind !== "PG_HOSTEL" && (
          <label className="field">
            Flat bedrooms / BHK (optional)
            <input name="bedrooms" type="number" min="0" max="2147483647" placeholder="0 for studio" defaultValue={post?.bedrooms ?? ""} />
          </label>
        )}
        {amenities.map(([key, label]) => (
          <label className="field" key={key}>
            {label}
            <select name={key} defaultValue={String(post?.[key] ?? "")}>
              <option value="">Unknown</option>
              <option value="true">Yes</option>
              <option value="false">No</option>
            </select>
          </label>
        ))}
        <label className="field field-wide">
          Your note (optional)
          <textarea name="note" maxLength={1000} rows={3} defaultValue={post?.note} />
        </label>
        <label className="field">
          Approximate latitude
          <input name="latitude" type="number" min={6.5} max={37.5} step="0.000001" required value={latitude} onChange={(event) => setLatitude(event.target.value)} />
        </label>
        <label className="field">
          Approximate longitude
          <input name="longitude" type="number" min={68} max={97.5} step="0.000001" required value={longitude} onChange={(event) => setLongitude(event.target.value)} />
        </label>
        <div className="field-wide">
          <Button type="button" variant="outline" aria-expanded={mapOpen} onClick={() => setMapOpen(!mapOpen)}>
            {mapOpen ? "Hide map" : "Choose area on map"}
          </Button>
          {mapOpen && <AreaMap onPoint={setPoint} point={point} pointHint="Choose the approximate locality. OpenNest shows an area around the point." />}
        </div>
        <div className="field-wide actions">
          <Button type="submit" disabled={saveBlocked}>{post ? "Save changes" : "Save draft"}</Button>
        </div>
      </fieldset>
    </form>
  );
}
