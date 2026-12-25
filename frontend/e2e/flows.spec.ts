import {
  test,
  expect,
  type Page,
  type APIRequestContext,
} from "@playwright/test";
import { z } from "zod";
import AxeBuilder from "@axe-core/playwright";

const primaryUi = process.env.E2E_PRIMARY_UI ?? "http://localhost:3000";

async function controlledMap(page: Page) {
  await page.route("https://api.maptiler.com/**", (route) =>
    route.fulfill({ json: { version: 8, sources: {}, layers: [] } }),
  );
}
test.beforeEach(async ({ page }) => {
  await controlledMap(page);
});

test("extension HTML attributes and session network failure are handled", async ({
  page,
}) => {
  let hydrationWarnings = 0;
  const uncaught: string[] = [];
  page.on("console", (message) => {
    if (
      message.type() === "error" &&
      /hydrated|hydration|didn.t match/i.test(message.text())
    )
      hydrationWarnings++;
  });
  page.on("pageerror", (error) => uncaught.push(error.name));
  await page.addInitScript(() => {
    const observer = new MutationObserver(apply);
    function apply() {
      if (document.documentElement) {
        document.documentElement.setAttribute(
          "data-ctrl-f-plus-layover-theme",
          "standard-dark",
        );
        observer.disconnect();
      }
    }
    observer.observe(document, { childList: true, subtree: true });
    apply();
  });
  await page.route("**/api/v1/users/me", (route) => route.abort("failed"));
  await page.goto("/login");
  await expect(
    page
      .getByRole("alert")
      .filter({ hasText: "OpenNest cannot reach a required service" }),
  ).toBeVisible();
  await expect(page.locator("html")).toHaveAttribute(
    "data-ctrl-f-plus-layover-theme",
    "standard-dark",
  );
  await expect(page.getByText("Sign-in unavailable", { exact: true })).toBeVisible();
  await expect(page.getByRole("link", { name: "Sign in", exact: true })).toHaveCount(0);
  await page.getByRole("link", { name: "List your place" }).click();
  await expect(page.getByText("Your session could not be checked.", { exact: false })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Sign in to continue" })).toHaveCount(0);
  await page.unroute("**/api/v1/users/me");
  await page.getByRole("button", { name: "Retry session check" }).click();
  await expect(page.getByRole("heading", { name: "Sign in to continue" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Sign in", exact: true })).toBeVisible();
  await expect(
    page.getByRole("alert").filter({ hasText: "OpenNest cannot reach a required service" }),
  ).toHaveCount(0);
  expect(hydrationWarnings).toBe(0);
  expect(uncaught).toEqual([]);
});

test("public search is keyboard accessible in both themes and survives map failure", async ({
  page,
}) => {
  await page.goto("/");
  if (process.env.OPENNEST_CAPTURE_PUBLIC_PREVIEW === "1") {
    await page.screenshot({
      path: "test-results/public-search-light.png",
      fullPage: false,
    });
  }
  await page.keyboard.press("Tab");
  await expect(
    page.getByRole("link", { name: "Skip to content" }),
  ).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.locator("#main")).toBeFocused();
  for (const dark of [false, true]) {
    if (dark)
      await page
        .getByRole("button", { name: "Use dark theme", exact: true })
        .click();
    const headerLogo = page.locator(".site-header .brand-mark");
    const logoPath = dark ? /\/opennest-logo-dark\.[^/]+\.webp$/ : /\/opennest-logo\.[^/]+\.webp$/;
    await expect(headerLogo).toHaveAttribute("src", logoPath);
    const logo = await headerLogo.evaluate((image: HTMLImageElement) => image.src);
    await expect(page.locator(".site-footer .brand-mark")).toHaveAttribute("src", logoPath);
    const asset = await page.request.get(logo);
    expect(asset.ok()).toBe(true);
    expect(asset.headers()["cache-control"]).toContain("immutable");
    expect((await asset.body()).length).toBeLessThan(10_000);
    await expect
      .poll(() =>
        page.evaluate(
          () =>
            document
              .getAnimations()
              .filter((animation) => animation.playState === "running").length,
        ),
      )
      .toBe(0);
    const result = await new AxeBuilder({ page })
      .withTags(["wcag2a", "wcag2aa", "wcag21aa"])
      .analyze();
    expect(
      result.violations.map((value) => ({
        id: value.id,
        nodes: value.nodes.map((node) => node.target),
      })),
    ).toEqual([]);
  }
  await page.unroute("https://api.maptiler.com/**");
  await page.route("https://api.maptiler.com/**", (route) => route.abort());
  await page.getByRole("button", { name: "Map view", exact: true }).click();
  await expect(
    page.getByText(
      "Map tiles could not load. Listings and coordinate fields remain available.",
    ),
  ).toBeVisible();
  await expect(page.locator(".listing-card:visible")).not.toHaveCount(0);
});

test("public search works without JavaScript at a narrow viewport", async ({ browser }) => {
  const context = await browser.newContext({
    baseURL: primaryUi,
    javaScriptEnabled: false,
    viewport: { width: 320, height: 720 },
  });
  try {
    const page = await context.newPage();
    await page.goto("/");
    await expect(page.locator(".listing-card").first()).toBeVisible();
    await page.getByText("All filters", { exact: true }).click();
    await expect(page.getByLabel("Minimum quoted rent, INR")).toBeVisible();
    await page.getByLabel("Where are you looking?").fill(" Pune ");
    await page.getByRole("button", { name: "Find my place" }).click();
    await expect(page).toHaveURL(/city=Pune/);
    expect(new URL(page.url()).searchParams.has("searchForm")).toBe(false);
    await expect(page.getByRole("heading", { name: "Places in Pune" })).toBeVisible();
    await page.getByLabel("Sort listings").selectOption("RENT_ASC");
    await page.getByRole("button", { name: "Apply", exact: true }).click();
    await expect(page).toHaveURL(/sort=RENT_ASC/);
    await expect(page).toHaveURL(/city=Pune/);
    await expect(page.locator(".listing-card h3")).toHaveText([
      "OpenNest test PG in Pune",
      "OpenNest test room in Pune",
      "OpenNest test entire flat in Pune",
    ]);

    await page.goto("/?city=Pune&category=PG_HOSTEL");
    await page.getByLabel("Place type").selectOption("FLAT");
    await page.getByText("All filters", { exact: true }).click();
    await page.getByLabel("Flat rental mode").selectOption("ENTIRE_FLAT");
    await page.getByLabel("Minimum bedrooms / BHK").fill("2");
    await page.getByRole("button", { name: "Find my place" }).click();
    await expect(page.locator(".listing-card h3")).toHaveText("OpenNest test entire flat in Pune");

    await page.getByText("All filters", { exact: true }).click();
    await page.getByLabel("Flat rental mode").selectOption("ROOM");
    await page.getByLabel("Minimum available rooms").fill("2");
    await page.getByRole("button", { name: "Find my place" }).click();
    await expect(page.locator(".listing-card h3")).toHaveText("OpenNest test room in Pune");
    expect(new URL(page.url()).searchParams.get("minTotalRooms")).toBe("2");

    const longCity = "W".repeat(120);
    await page.goto(`/?city=${longCity}`);
    await expect(page.getByRole("heading", { name: `Places in ${longCity}` })).toBeVisible();
    expect(await page.locator("html").evaluate((root) => root.scrollWidth)).toBe(320);
  } finally {
    await context.close();
  }
});

const ownerPhone = "+910000000001",
  seekerPhone = "+910000000002";
async function controlledProvider(
  request: APIRequestContext,
  provider: "telegram" | "google",
  data: Record<string, string | null>,
) {
  const origin = new URL(process.env.E2E_CONTROL_ORIGIN ?? "");
  origin.hostname = "127.0.0.1";
  const response = await request.post(new URL("/" + provider, origin).href, {
    headers: {
      "X-Control-Secret": process.env.E2E_CONTROL_SECRET ?? "",
      Connection: "close",
    },
    data,
  }).catch(() => {
    throw new Error("The local sign-in simulator could not be reached.");
  });
  expect(response.ok()).toBe(true);
  return response.json();
}

async function signIn(
  page: Page,
  request: APIRequestContext,
  phoneNumber: string,
) {
  await page.goto("/login");
  await page.getByLabel("Phone number", { exact: true }).fill(phoneNumber.slice(3));
  await page.getByRole("button", { name: "Continue with Telegram" }).click();
  const link = page.getByRole("link", { name: "Open Telegram" });
  await expect(link).toBeVisible();
  const botUrl = await link.getAttribute("href");
  const result = await controlledProvider(request, "telegram", { botUrl, phoneNumber });
  const { code } = z.object({ code: z.string() }).parse(result);
  await page.getByLabel("Telegram code", { exact: true }).fill(code);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();
  const name = page.getByLabel("Full name", { exact: true });
  const signedIn = page.getByRole("button", { name: "Sign out" });
  await expect(name.or(signedIn)).toBeVisible();
  if (await name.isVisible()) {
    await name.fill("Fabricated OpenNest member");
    await page.getByRole("button", { name: "Create account", exact: true }).click();
  }
  await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
}

test("Google signs into the same account after one Telegram signup", async ({ page, request }) => {
  await page.route("https://accounts.google.com/**", async (route) => {
    const result = await controlledProvider(request, "google", { googleUrl: route.request().url() });
    const { location } = z.object({ location: z.url() }).parse(result);
    await route.fulfill({ status: 302, headers: { location } });
  });
  await signIn(page, request, "+910000000004");
  await page.goto("/account");
  await page.getByRole("button", { name: "Link Google account" }).click();
  await expect(page.getByText("Google account linked.")).toBeVisible();
  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  await expect(page.getByRole("link", { name: "Sign in", exact: true })).toBeVisible();
  await page.goto("/login?returnTo=/account");
  await page.getByRole("button", { name: "Continue with Google" }).click();
  await expect(page.getByRole("heading", { name: "My account" })).toBeVisible();
  await expect(page.getByText("+910000000004", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Unlink Google" }).click();
  await page.getByRole("button", { name: "Confirm unlink" }).click();
  await expect(page.getByRole("button", { name: "Continue with Telegram" })).toBeVisible();
});

async function image(page: Page, width = 40, height = 40) {
  const base64 = await page.evaluate(
    ({ width, height }) => {
      const canvas = document.createElement("canvas");
      canvas.width = width;
      canvas.height = height;
      const ctx = canvas.getContext("2d");
      if (!ctx) throw new Error("Canvas unavailable");
      ctx.fillStyle = getComputedStyle(
        document.documentElement,
      ).getPropertyValue("--primary");
      ctx.fillRect(0, 0, width, height);
      return canvas.toDataURL("image/png").split(",")[1];
    },
    { width, height },
  );
  return {
    name: "fabricated-room.png",
    mimeType: "image/png",
    buffer: Buffer.from(base64, "base64"),
  };
}

test("admin publishes and unpublishes a Housing.com post in homepage search and map", async ({ page, request }) => {
  await signIn(page, request, "+910000000003");
  await page.goto("/account");
  await page.getByRole("link", { name: "External listings" }).click();
  await page.getByRole("button", { name: "Add listing" }).click();
  const title = "Fabricated Housing.com PG";
  const source = "https://housing.com/paying-guests/99999999-fabricated-browser-post";
  await page.getByLabel("Housing.com listing URL").fill(`${source}?tracking=sample`);
  await page.getByLabel("Headline").fill(title);
  await page.getByLabel("Flat bedrooms / BHK").fill("2");
  await page.getByLabel("Rental type").selectOption("PG_HOSTEL");
  await expect(page.getByLabel("Flat bedrooms / BHK")).toHaveCount(0);
  await page.getByLabel("Monthly rent in INR per person").fill("8500");
  await page.getByLabel("Wi-Fi").selectOption("true");
  await page.getByLabel("Gym").selectOption("false");
  await page.getByLabel("City", { exact: true }).fill("Map Test City");
  await page.getByLabel("Locality", { exact: true }).fill("Map Test Area");
  await page.getByLabel("Approximate latitude").fill("18.521234");
  await page.getByLabel("Approximate longitude").fill("73.854321");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByText("Draft saved. You can publish it when it is ready.")).toBeVisible();

  const home = "/?city=Map%20Test%20City";
  await page.goto(home);
  await expect(page.getByRole("heading", { name: title })).toHaveCount(0);
  await page.goto("/admin/external-listings");
  await page.getByRole("button", { name: "Edit listing" }).click();
  const draftHeadline = "Fabricated unfinished headline";
  await expect(page.getByLabel("Monthly rent in INR per person")).toHaveValue("8500");
  await expect(page.getByLabel("Gym")).toHaveValue("false");
  await expect(page.getByLabel("Swimming pool")).toHaveValue("");
  const headline = page.getByLabel("Headline", { exact: true });
  await headline.fill(draftHeadline);
  await page.getByRole("button", { name: "Publish draft" }).click();
  await expect(page.getByText("Listing is visible on the homepage and map.")).toBeVisible();
  await expect(headline).toHaveValue(draftHeadline);

  const otherTab = await page.context().newPage();
  const competingHeadline = "Fabricated headline saved in another tab";
  try {
    await otherTab.goto("/admin/external-listings");
    await otherTab.getByRole("button", { name: "Edit listing" }).click();
    await otherTab.getByLabel("Headline", { exact: true }).fill(competingHeadline);
    await otherTab.getByRole("button", { name: "Save changes" }).click();
    await expect(otherTab.getByRole("region", { name: "Saved external listings" })
      .getByRole("heading", { name: competingHeadline, exact: true })).toBeVisible();
  } finally {
    await otherTab.close();
  }
  let writes = 0;
  page.on("request", (entry) => {
    if (entry.method() === "PATCH" && entry.url().includes("/api/v1/admin/external-listings/")) writes++;
  });
  const save = page.getByRole("button", { name: "Save changes" });
  await save.click();
  await expect(save).toBeDisabled();
  await page.getByRole("button", { name: "Load current post" }).click();
  const current = page.getByRole("complementary", { name: "Current saved post" });
  await expect(current.getByText(competingHeadline, { exact: true })).toBeVisible();
  await expect(page.getByRole("region", { name: "Saved external listings" })
    .getByRole("heading", { name: competingHeadline, exact: true })).toBeVisible();
  await expect(headline).toHaveValue(draftHeadline);
  expect(writes).toBe(1);
  await save.click();
  await expect(page.getByRole("region", { name: "Saved external listings" })
    .getByRole("heading", { name: draftHeadline, exact: true })).toBeVisible();
  const card = page.locator(".listing-card").filter({ hasText: draftHeadline });
  await page.goto(home + "&maxRent=8499");
  await expect(card).toHaveCount(0);
  await page.goto(home + "&hasSwimmingPool=false");
  await expect(card).toHaveCount(0);
  await page.goto(home + "&minRent=8500&maxRent=8500&hasWifi=true&hasGym=false");
  await expect(card.getByText("INR 8,500 / person / month")).toBeVisible();
  await expect(card.getByLabel("Wi-Fi")).toBeVisible();
  await expect(card.getByText("External listing · Housing.com")).toBeVisible();
  await expect(card.getByRole("link", { name: "View on Housing.com" })).toHaveAttribute("href", source);
  await expect(card.locator("img")).toHaveCount(0);

  const webgl = await page.evaluate(() => Boolean(document.createElement("canvas").getContext("webgl2")));
  await page.getByRole("button", { name: "Map view" }).click();
  if (webgl) {
    await expect(page.getByText("Location map ready", { exact: true })).toBeVisible();
    await page.locator(".area-map .maplibregl-marker").click();
    await expect(card).toHaveClass(/listing-selected/);
  } else {
    await expect(page.getByText("Map unavailable", { exact: true })).toBeVisible();
    await expect(card).toBeVisible();
  }

  await page.goto("/admin/external-listings");
  await page.getByRole("button", { name: "Edit listing" }).click();
  await page.getByLabel("Rental type").selectOption("ENTIRE_FLAT");
  await page.getByLabel("Housing.com listing URL").fill("https://housing.com/rent/99999999-fabricated-browser-post");
  await page.getByLabel("Flat bedrooms / BHK").fill("2");
  await page.getByLabel("Monthly rent in INR per property").fill("19000");
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByText("Listing is visible on the homepage and map.")).toBeVisible();
  await page.goto(home + "&minBedrooms=3");
  await expect(card).toHaveCount(0);
  await page.goto(home + "&minBedrooms=2&maxBedrooms=2&maxRent=19000&hasWifi=true");
  await expect(card.getByText("2 BHK")).toBeVisible();
  await expect(card.getByText("INR 19,000 / property / month")).toBeVisible();
  await page.goto("/admin/external-listings");
  await page.getByRole("button", { name: "Unpublish", exact: true }).click();
  await expect(page.getByText("Listing unpublished.")).toBeVisible();
  await page.goto(home);
  await expect(page.getByRole("heading", { name: draftHeadline })).toHaveCount(0);
});

test("Telegram, all rental modes, direct uploads, publication, reveals, reviews, and pause", async ({
  page,
  request,
  browser,
}) => {
  test.setTimeout(240000);
  await signIn(page, request, ownerPhone);
  await page.goto("/login?returnTo=%2Fmy-listings");
  await expect(page.getByRole("heading", { name: "You’re signed in" })).toBeVisible();
  await expect(page.getByRole("textbox", { name: /mobile number/i })).toHaveCount(0);
  await page.getByRole("link", { name: "Continue", exact: true }).click();
  await expect(page).toHaveURL(/\/my-listings$/);
  let reservationRequests = 0;
  page.on("request", (request) => {
    if (request.url().endsWith("/images/presign")) reservationRequests++;
  });
  const ids: string[] = [];
  const longTitle = `OpenNest ${"W".repeat(150)}`;
  for (const [index, category, mode, city] of [
    [0, "FLAT", "ENTIRE_FLAT", "Pune"],
    [1, "FLAT", "ROOM", "Delhi"],
    [2, "PG_HOSTEL", "", "Hyderabad"],
  ] satisfies [number, string, string, string][]) {
    await page.goto("/my-listings/new");
    await page
      .getByLabel("Listing title", { exact: true })
      .fill(index === 0 ? longTitle : `OpenNest fabricated place ${index}`);
    await page
      .getByRole("combobox", { name: "Category", exact: true })
      .selectOption(category);
    if (category === "FLAT")
      await page
        .getByRole("combobox", { name: "Rental mode", exact: true })
        .selectOption(mode);
    await page
      .getByLabel("Description", { exact: true })
      .fill(
        "Fabricated browser acceptance listing. No real accommodation or contact data.",
      );
    await page.getByLabel("City", { exact: true }).fill(city);
    await page
      .getByLabel("Locality", { exact: true })
      .fill("Fabricated neighborhood");
    await page
      .getByLabel("Private street address", { exact: true })
      .fill("Fabricated private test address");
    await page.getByLabel("Latitude", { exact: true }).fill("18.520400");
    await page.getByLabel("Longitude", { exact: true }).fill("73.856700");
    await page.getByLabel(/Monthly rent, INR/).fill(String(12000 + index));
    if (mode !== "ENTIRE_FLAT")
      await page.getByLabel("Male rooms available", { exact: true }).fill("2");
    await page.getByRole("button", { name: "Save private draft" }).click();
    await expect(
      page.getByRole("heading", { name: "Publication checklist" }),
    ).toBeVisible();
    const id = page.url().split("/").at(-1);
    if (!id) throw new Error("Draft URL missing");
    ids.push(id);
    await expect(
      page.getByRole("button", { name: "Publish listing" }),
    ).toBeDisabled();
    const publicDraft = await request.get(
      `${process.env.E2E_PRIMARY_API}/api/v1/listings/${id}`,
    );
    expect(publicDraft.status()).toBe(404);
    expect((await request.get(`/listings/${id}`)).status()).toBe(404);
    let sourcePhotoBytes = 0;
    for (const segment of category === "FLAT"
      ? ["ROOM", "HALL", "BATHROOM", "KITCHEN"]
      : ["ROOM", "BATHROOM"]) {
      await page
        .getByRole("combobox", { name: "Photo segment", exact: true })
        .selectOption(segment);
      const sourcePhoto = await image(
        page,
        index === 2 && segment === "ROOM" ? 6000 : 40,
        index === 2 && segment === "ROOM" ? 4000 : 40,
      );
      if (segment === "ROOM") sourcePhotoBytes = sourcePhoto.buffer.length;
      await page.getByLabel("Choose photos", { exact: true }).setInputFiles(sourcePhoto);
      const retryTransport = index === 0 && segment === "ROOM";
      const priorReservations = reservationRequests;
      if (retryTransport)
        await page.route(
          "**/storage/staging/**",
          (route) => route.abort("failed"),
          { times: 1 },
        );
      await page
        .getByRole("button", { name: "Upload photo", exact: true })
        .click();
      if (retryTransport) {
        await page
          .getByRole("button", { name: "Retry photo", exact: true })
          .click();
      }
      await expect(
        page.getByRole("button", { name: "Upload photo", exact: true }),
      ).toHaveCount(0);
      await expect(
        page.getByRole("status").filter({ hasText: /^Validated$/ }),
      ).toHaveCount(
        (category === "FLAT"
          ? ["ROOM", "HALL", "BATHROOM", "KITCHEN"]
          : ["ROOM", "BATHROOM"]
        ).indexOf(segment) + 1,
      );
      if (retryTransport)
        expect(reservationRequests - priorReservations).toBe(1);
    }
    await page
      .getByRole("button", { name: "Publish listing", exact: true })
      .click();
    await expect(
      page.getByRole("button", { name: "Pause listing", exact: true }),
    ).toBeVisible();
    const publicResponse = await request.get(
      `${process.env.E2E_PRIMARY_API}/api/v1/listings/${id}`,
    );
    expect(publicResponse.headers()["cache-control"]).toContain("no-store");
    const body = z
      .record(z.string(), z.unknown())
      .parse(await publicResponse.json());
    const photos = z
      .array(
        z.object({
          contentType: z.string(),
          width: z.number(),
          height: z.number(),
          url: z.string(),
        }),
      )
      .parse(body.images);
    expect(photos.every((photo) => photo.contentType === "image/avif")).toBe(
      true,
    );
    const first = photos.at(0);
    if (!first) throw new Error("Validated photo missing");
    expect(first.width).toBe(index === 2 ? 2048 : 40);
    expect(first.height).toBe(index === 2 ? 1365 : 40);
    const finalPhoto = await request.get(first.url);
    const photoBytes = await finalPhoto.body();
    expect(photoBytes.toString("ascii", 4, 8)).toBe("ftyp");
    expect(photoBytes.toString("ascii", 8, 12)).toBe("avif");
    expect(photoBytes.length).toBeGreaterThan(0);
    if (index === 2) expect(photoBytes.length).toBeLessThan(sourcePhotoBytes);
    const rendered = await page.evaluate(async (url) => {
      const photo = new Image();
      photo.src = url;
      await photo.decode();
      return { width: photo.naturalWidth, height: photo.naturalHeight };
    }, first.url);
    expect(rendered).toEqual({ width: first.width, height: first.height });
    expect(body).not.toHaveProperty("privateAddress");
    expect(body).not.toHaveProperty("latitude");
    expect(body).not.toHaveProperty("phoneNumber");
    expect(body.publicLocation).toEqual({
      latitude: 18.53,
      longitude: 73.85,
      radiusMeters: 2000,
    });
  }
  await page.goto("/?minRent=12000&maxRent=12002");
  await expect(page.locator(".listing-card:visible")).toHaveCount(3);
  const htmlResponse = await request.get("/");
  expect(htmlResponse.headers()["cache-control"]).toContain("no-store");
  await expect(
    page
      .getByText("INR 12,000 / property / month", { exact: true })
      .filter({ visible: true }),
  ).toBeVisible();
  await expect(
    page
      .getByText("INR 12,001 / room / month", { exact: true })
      .filter({ visible: true }),
  ).toBeVisible();
  await expect(
    page
      .getByText("INR 12,002 / person / month", { exact: true })
      .filter({ visible: true }),
  ).toBeVisible();
  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  const seeker = await browser.newContext({ baseURL: primaryUi });
  const seekerPage = await seeker.newPage();
  await controlledMap(seekerPage);
  await signIn(seekerPage, request, seekerPhone);
  await seekerPage.setViewportSize({ width: 320, height: 720 });
  let mapRequests = 0;
  seekerPage.on("request", (request) => {
    if (new URL(request.url()).hostname === "api.maptiler.com") mapRequests++;
  });
  await seekerPage.route("**/storage/final/**", (route) => route.fulfill({ status: 403 }));
  await seekerPage.goto(`/listings/${ids[0]}`);
  await expect(seekerPage).toHaveTitle(`${longTitle} in FABRICATED NEIGHBORHOOD, PUNE | OpenNest`);
  expect(await seekerPage.locator("html").evaluate((root) => root.scrollWidth)).toBe(320);
  const contact = seekerPage.getByRole("button", { name: "Reveal owner contact", exact: true });
  const mapToggle = seekerPage.getByRole("button", { name: "Show approximate map" });
  await expect(contact).toBeEnabled();
  await contact.focus();
  await seekerPage.keyboard.press("Tab");
  await expect(mapToggle).toBeFocused();
  expect(mapRequests).toBe(0);
  const webglAvailable = await seekerPage.evaluate(
    () => Boolean(document.createElement("canvas").getContext("webgl2")),
  );
  const mapResponse = webglAvailable ? seekerPage.waitForResponse("https://api.maptiler.com/**") : null;
  await mapToggle.click();
  await expect(seekerPage.getByRole("button", { name: "Hide approximate map" })).toHaveAttribute("aria-expanded", "true");
  if (mapResponse) expect((await mapResponse).ok()).toBe(true);

  await seekerPage.unroute("**/storage/final/**");
  const refresh = seekerPage.getByRole("button", { name: "Refresh photos", exact: true }).first();
  await expect(refresh).toBeVisible();
  const freshListing = seekerPage.waitForResponse((response) =>
    new URL(response.url()).pathname === `/api/v1/listings/${ids[0]}`,
  );
  await refresh.click();
  const freshResponse = await freshListing;
  expect(freshResponse.ok()).toBe(true);
  expect(freshResponse.headers()["cache-control"]).toContain("no-store");
  expect(await freshResponse.request().headerValue("cookie")).toBeNull();
  await expect.poll(async () =>
    seekerPage.locator(".photo-gallery img").first().evaluate((image: HTMLImageElement) => image.naturalWidth),
  ).toBeGreaterThan(0);
  await expect(seekerPage.locator(".photo-gallery img").first()).toHaveAttribute("fetchpriority", "high");
  await seekerPage.setViewportSize({ width: 1280, height: 800 });
  await seekerPage
    .getByRole("button", { name: "Reveal owner contact", exact: true })
    .click();
  await expect(
    seekerPage.getByRole("link", { name: "Open WhatsApp" }),
  ).toBeVisible();
  await expect(
    seekerPage.getByText(/9 distinct contacts remaining/),
  ).toBeVisible();
  await seekerPage
    .getByLabel("Comment, optional", { exact: true })
    .fill("Fabricated experience to check report conversion.");
  await seekerPage
    .getByRole("button", { name: "Submit review", exact: true })
    .click();
  await expect(
    seekerPage.getByText("Your review is saved.", { exact: false }),
  ).toBeVisible();
  await seekerPage
    .getByRole("button", { name: "Report brokerage request", exact: true })
    .click();
  await expect(seekerPage.getByRole("dialog")).toBeVisible();
  await seekerPage
    .getByRole("button", { name: "Confirm report", exact: true })
    .click();
  await expect(
    seekerPage.getByText("Fabricated experience to check report conversion.", {
      exact: true,
    }),
  ).toBeVisible();
  await expect(
    seekerPage.getByText(
      "Brokerage reported. This is an allegation, not a finding of misconduct.",
    ),
  ).toBeVisible();
  await seekerPage
    .getByRole("button", { name: "Sign out", exact: true })
    .click();
  await expect(
    seekerPage.getByRole("link", { name: "Open WhatsApp" }),
  ).toHaveCount(0);
  await seeker.close();
  await signIn(page, request, ownerPhone);
  await page.goto(`/my-listings/${ids[0]}`);
  await page
    .getByRole("button", { name: "Pause listing", exact: true })
    .click();
  await expect(
    page.getByRole("button", { name: "Publish listing", exact: true }),
  ).toBeVisible();
  const paused = await request.get(
    `${process.env.E2E_PRIMARY_API}/api/v1/listings/${ids[0]}`,
  );
  expect(paused.status()).toBe(404);
  await page.getByRole("button", { name: "Delete listing", exact: true }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Delete listing", exact: true }).click();
  await expect(page).toHaveURL(/\/my-listings$/);
  await expect(page.locator(`h2 a[href="/my-listings/${ids[1]}"]`)).toBeVisible();
  await expect(page.locator(`a[href="/my-listings/${ids[0]}"]`)).toHaveCount(0);
});

test("public URL search, back navigation, mobile controls, and retired recruiter URLs", async ({
  page,
  request,
}) => {
  await page.goto("/");
  await expect(page.locator(".listing-card:visible")).not.toHaveCount(0);
  await page.getByText("All filters", { exact: true }).click();
  await page
    .getByRole("textbox", { name: "Where are you looking?", exact: true })
    .fill("Pune");
  await page
    .getByRole("button", { name: "Find my place", exact: true })
    .click();
  await expect(page).toHaveURL(/city=Pune/);
  const sortControl = page.getByRole("combobox", { name: "Sort listings", exact: true });
  await sortControl.focus();
  await sortControl.selectOption("RENT_ASC");
  await expect(page).toHaveURL(/sort=RENT_ASC/);
  await expect(page).toHaveURL(/page=0/);
  await expect(sortControl).toBeFocused();
  await page.goBack();
  await expect(
    page.getByRole("combobox", { name: "Sort listings", exact: true }),
  ).toHaveValue("NEWEST");
  await page.evaluate(() => {
    for (const [id, value] of [["sort", "RENT_DESC"], ["size", "10"]]) {
      const field = document.getElementById(id);
      if (!(field instanceof HTMLSelectElement)) throw new Error("Search select missing");
      field.value = value;
      field.dispatchEvent(new Event("change", { bubbles: true }));
    }
  });
  await expect(page).toHaveURL(/sort=RENT_DESC/);
  await expect(page).toHaveURL(/size=10/);
  await page.goto("/?page=1&size=1");
  await expect(
    page.getByRole("link", { name: "Page 2", exact: true }),
  ).toHaveAttribute("aria-current", "page");
  await page
    .getByRole("combobox", { name: "Results per page", exact: true })
    .selectOption("20");
  await expect(page).toHaveURL(/page=0/);
  const webglAvailable = await page.evaluate(
    () => Boolean(document.createElement("canvas").getContext("webgl2")),
  );
  const workerErrors: string[] = [];
  page.on("console", (message) => {
    if (message.type() === "error" && /Worker failed to load/i.test(message.text()))
      workerErrors.push("Map worker failed to load");
  });
  const workerResponse = webglAvailable
    ? page.waitForResponse((response) => {
        const url = new URL(response.url());
        return url.origin === primaryUi && /maplibre-gl-worker\.[^/]+\.mjs$/.test(url.pathname);
      })
    : null;
  await page.getByRole("button", { name: "Map view", exact: true }).click();
  await expect(
    page
      .getByRole("status")
      .filter({ hasText: webglAvailable ? "Location map ready" : "Map unavailable" }),
  ).toBeVisible();
  if (workerResponse) {
    const response = await workerResponse;
    expect(response.status()).toBe(200);
    expect(response.headers()["content-type"]).toMatch(/javascript/);
  }
  expect(workerErrors).toEqual([]);
  await expect(page.locator(".listing-card").first()).toBeVisible();
  await page.goto("/?size=1");
  await page.getByRole("button", { name: "Map view", exact: true }).click();
  const firstCard = page.locator(".listing-card h3 a").first();
  await firstCard.focus();
  await expect(page.locator(".listing-selected")).toHaveCount(1);
  const previousTitle = await firstCard.textContent();
  await page.getByRole("link", { name: "Next page", exact: true }).press("Enter");
  await expect(page).toHaveURL(/page=1/);
  await expect(firstCard).not.toHaveText(previousTitle ?? "");
  await expect(page.getByRole("button", { name: "List view", exact: true })).toHaveAttribute("aria-pressed", "true");
  await expect(page.locator(".listing-selected")).toHaveCount(0);
  for (const path of ["/recruiter-sandbox", "/recruiter-sandbox/personas"]) {
    expect((await request.get(path)).status()).toBe(404);
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/");
  await page.getByText("All filters", { exact: true }).click();
  await page
    .getByRole("combobox", { name: "Place type", exact: true })
    .selectOption("PG_HOSTEL");
  await expect(
    page.getByRole("spinbutton", {
      name: "Minimum bedrooms / BHK",
      exact: true,
    }),
  ).toHaveCount(0);
  await page
    .getByRole("button", { name: "Find my place", exact: true })
    .click();
  await expect(page).toHaveURL(/category=PG_HOSTEL/);
  await expect(
    page.getByRole("button", { name: "Use dark theme", exact: true }),
  ).toBeVisible();
  await page
    .getByRole("button", { name: "Use dark theme", exact: true })
    .click();
  await expect(page.locator("html")).toHaveClass("dark");
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth > window.innerWidth,
  );
  expect(overflow).toBe(false);
  await page.goto("/?sort=unknown");
  await expect(
    page.getByRole("alert").filter({ hasText: "unsupported" }),
  ).toBeVisible();
});
