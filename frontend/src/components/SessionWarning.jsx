import { useEffect, useRef, useState } from "react";
import { useAuth } from "../auth/AuthContext.jsx";

const WARN_BEFORE_MS = 2 * 60 * 1000; // spec 6: warn at 13 of 15 idle minutes

function format(ms) {
  const total = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, "0")}`;
}

/**
 * The countdown is computed locally from the server's X-Session-Expires-At; nothing here polls the API
 * (that would keep the session alive forever). Only "Stay signed in" calls it.
 */
export default function SessionWarning() {
  const { user, expiresAt, clockOffset, keepAlive, signOut, expire } = useAuth();
  const [now, setNow] = useState(() => Date.now());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const stayRef = useRef(null);

  const absoluteAt = user?.absoluteExpiresAt ? Date.parse(user.absoluteExpiresAt) : Infinity;
  const endsAt = Math.min(expiresAt ?? Infinity, absoluteAt);
  const canExtend = absoluteAt > (expiresAt ?? 0); // the 8 hour limit cannot be extended
  const remaining = endsAt - (now + clockOffset.current);
  const warning = Number.isFinite(endsAt) && remaining <= WARN_BEFORE_MS;

  // Sleep until the warning is due, then tick once a second to redraw the countdown.
  useEffect(() => {
    if (!Number.isFinite(endsAt)) return undefined;
    const untilWarning = endsAt - WARN_BEFORE_MS - (Date.now() + clockOffset.current);
    if (untilWarning > 0) {
      const id = setTimeout(() => setNow(Date.now()), untilWarning);
      return () => clearTimeout(id);
    }
    setNow(Date.now());
    const id = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(id);
  }, [endsAt, warning, clockOffset]);

  useEffect(() => {
    if (warning && remaining <= 0) expire();
  }, [warning, remaining, expire]);

  useEffect(() => {
    if (warning) {
      setError(null);
      stayRef.current?.focus();
    }
  }, [warning]);

  if (!warning || remaining <= 0) return null;

  async function stay() {
    setBusy(true);
    setError(null);
    try {
      await keepAlive(); // the response's expiry header closes this dialog
    } catch (err) {
      setError(err.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="modal-backdrop">
      <div
        className="modal-content session-warning"
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="session-warning-title"
        aria-describedby="session-warning-text"
      >
        <h3 id="session-warning-title" className="login-heading">
          Still there?
        </h3>
        <p id="session-warning-text" className="login-sub">
          {canExtend
            ? "For your security you will be signed out soon because of inactivity."
            : "Your sign-in time limit is almost up. You will need to sign in again."}
        </p>
        <p className="session-countdown" aria-hidden="true">
          {format(remaining)}
        </p>
        {error && (
          <div className="login-error" role="alert">
            {error}
          </div>
        )}
        <div className="modal-actions">
          <button type="button" className="secondary-btn" onClick={signOut}>
            Log out now
          </button>
          {canExtend && (
            <button type="button" className="primary-btn" ref={stayRef} disabled={busy} onClick={stay}>
              Stay signed in
            </button>
          )}
        </div>
      </div>
    </div>
  );
}
