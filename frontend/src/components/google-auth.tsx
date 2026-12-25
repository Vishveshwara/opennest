"use client";

import { useEffect, useState } from "react";
import { z } from "zod";
import { ApiError, errorMessage } from "@/lib/api";
import { safeReturnPath } from "@/lib/search";
import { useSession } from "./session";
import { Notice } from "./common";
import { Button } from "./ui/button";

const path = "/api/v1/auth/google";
const destination = "opennest.google.returnTo";
const statusSchema = z.object({
  enabled: z.boolean(),
  linked: z.boolean(),
  canManage: z.boolean(),
});
const startSchema = z.object({
  url: z.url().refine((value) => {
    const url = new URL(value);
    return (
      url.origin === "https://accounts.google.com" &&
      url.pathname === "/o/oauth2/v2/auth" &&
      !url.username && !url.password
    );
  }),
});

export function googleReturnPath() {
  try {
    const value = sessionStorage.getItem(destination);
    sessionStorage.removeItem(destination);
    return safeReturnPath(value);
  } catch {
    return "/";
  }
}

export function GoogleAuth({ returnTo, disabled = false }: {
  returnTo?: string;
  disabled?: boolean;
}) {
  const { api, account, logout } = useSession();
  const [status, setStatus] = useState<z.infer<typeof statusSchema>>();
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const [notice, setNotice] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    void api.probe(path, statusSchema, controller.signal).then((value) => {
      if (controller.signal.aborted) return;
      setStatus(value);
      const result = new URLSearchParams(window.location.search).get("google");
      if (result === "linked" && value.linked) setNotice("Google account linked.");
      if (result === "failed") setError("Google could not complete this request. Try again or choose another account.");
      if (result === "unlinked" && !account)
        setError("This Google account isn’t linked. Sign in with Telegram and link Google in My account.");
    }).catch(() => {
      if (!controller.signal.aborted && account) setError("Sign-in options are unavailable. Refresh to try again.");
    });
    return () => controller.abort();
  }, [api, account]);

  async function change(action: "link" | "replace" | "login" | "unlink") {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      if (action === "unlink") {
        const result = await api.request(
          path + "/unlink", z.object({ signedOut: z.boolean() }), "POST",
        );
        if (result.signedOut) window.location.replace("/login");
        else {
          setStatus({ enabled: true, linked: false, canManage: true });
          setConfirm(false);
          setNotice("Google account unlinked.");
          setBusy(false);
        }
        return;
      }
      const result = await api.request(path + "/" + action, startSchema, "POST");
      if (action === "login") {
        try {
          sessionStorage.setItem(destination, safeReturnPath(returnTo ?? null));
        } catch {
          window.location.assign(result.url);
          return;
        }
      }
      window.location.assign(result.url);
    } catch (failure) {
      setBusy(false);
      if (failure instanceof ApiError && failure.status === 403 && status && account)
        setStatus({ ...status, canManage: false });
      else setError(errorMessage(failure));
    }
  }

  if (!status?.enabled) return error ? <Notice error>{error}</Notice> : null;
  return (
    <div className="stack my-5 border-t border-border pt-5">
      {error && <Notice error>{error}</Notice>}
      {notice && <Notice>{notice}</Notice>}
      {!account ? (
        <>
          <Button type="button" variant="outline" disabled={disabled || busy}
            onClick={() => void change("login")}>
            Continue with Google
          </Button>
          <p className="fine-print">For returning members who linked Google in My account.</p>
        </>
      ) : (
        <>
          <h3>Google sign-in</h3>
          <p className="fine-print">
            {status.linked
              ? "Linked. You can use Google or Telegram to sign in to this account."
              : "Link a Google account to sign in next time without opening Telegram."}
          </p>
          {!status.canManage ? (
            <>
              <p>Sign in again to change your sign-in options.</p>
              <Button variant="outline" onClick={() => void logout()}>Sign out</Button>
            </>
          ) : confirm ? (
            <>
              <p>Unlinking signs out all Google sessions. You’ll need Telegram to sign in again. Only continue if you still have access to Telegram.</p>
              <Button disabled={busy} onClick={() => void change("unlink")}>Confirm unlink</Button>
              <Button disabled={busy} variant="ghost" onClick={() => setConfirm(false)}>Cancel</Button>
            </>
          ) : (
            <>
              <Button variant="outline" disabled={busy}
                onClick={() => void change(status.linked ? "replace" : "link")}>
                {status.linked ? "Change Google account" : "Link Google account"}
              </Button>
              {status.linked && (
                <Button variant="ghost" disabled={busy} onClick={() => setConfirm(true)}>Unlink Google</Button>
              )}
            </>
          )}
        </>
      )}
    </div>
  );
}
