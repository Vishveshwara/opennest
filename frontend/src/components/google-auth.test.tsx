import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { GoogleAuth, googleReturnPath } from "./google-auth";

const session = vi.hoisted(() => ({
  account: null as { id: string } | null,
  api: { request: vi.fn(), probe: vi.fn() },
  logout: vi.fn(),
}));
vi.mock("./session", () => ({ useSession: () => session }));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  session.account = null;
  window.history.replaceState(null, "", "/");
});

it("offers Google to returning visitors and explains unlinked accounts", async () => {
  window.history.replaceState(null, "", "/login?google=unlinked");
  session.api.probe.mockResolvedValue({ enabled: true, linked: false, canManage: false });
  session.api.request.mockRejectedValue(new Error());
  render(<GoogleAuth />);
  expect(await screen.findByRole("alert")).toHaveTextContent("Sign in with Telegram");
  fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
  expect(session.api.request).toHaveBeenCalledWith("/api/v1/auth/google/login", expect.anything(), "POST");
  await screen.findByText(/could not complete/);
});

it("requires confirmation before removing Google and offers linking again", async () => {
  session.account = { id: "account" };
  session.api.probe.mockResolvedValue({ enabled: true, linked: true, canManage: true });
  session.api.request.mockResolvedValue({ signedOut: false });
  render(<GoogleAuth />);
  expect(await screen.findByText("Change Google account")).toBeVisible();
  fireEvent.click(screen.getByText("Unlink Google"));
  expect(screen.getByText(/need Telegram/)).toBeVisible();
  expect(session.api.request).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText("Confirm unlink"));
  expect(await screen.findByText("Link Google account")).toBeVisible();
  expect(session.api.request).toHaveBeenCalledWith("/api/v1/auth/google/unlink", expect.anything(), "POST");
});

it("requires a recent sign-in from either provider to change Google", async () => {
  session.account = { id: "account" };
  session.api.probe.mockResolvedValue({ enabled: true, linked: true, canManage: false });
  render(<GoogleAuth />);
  fireEvent.click(await screen.findByText("Sign out"));
  await waitFor(() => expect(session.logout).toHaveBeenCalledOnce());
  expect(screen.queryByText("Unlink Google")).toBeNull();
});

it("accepts only local return paths and consumes them once", () => {
  sessionStorage.setItem("opennest.google.returnTo", "//example.invalid");
  expect(googleReturnPath()).toBe("/");
  sessionStorage.setItem("opennest.google.returnTo", "/account");
  expect(googleReturnPath()).toBe("/account");
  expect(googleReturnPath()).toBe("/");
});
