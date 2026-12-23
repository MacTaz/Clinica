import { useState } from "react";
import { authApi } from "../../api/auth.js";
import AuthLayout from "../../components/AuthLayout.jsx";

// Mirrors SECURITY_SPEC 5.1 for feedback only; the server enforces it (and the common-password blocklist).
function policyChecks(password, username) {
  return [
    { label: "12 to 64 characters", ok: password.length >= 12 && password.length <= 64 },
    { label: "At most 72 bytes", ok: new TextEncoder().encode(password).length <= 72 },
    { label: "At least one letter", ok: /\p{L}/u.test(password) },
    { label: "At least one digit", ok: /\d/.test(password) },
    {
      label: "Does not contain your username",
      ok: !username || !password.toLowerCase().includes(username.toLowerCase()),
    },
  ];
}

export default function ChangePasswordScreen({ username, onDone }) {
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [error, setError] = useState(null);
  const [submitting, setSubmitting] = useState(false);

  const checks = policyChecks(next, username);
  const matches = next !== "" && next === confirm;
  const valid = current && checks.every((c) => c.ok) && matches && next !== current;

  async function handleSubmit(event) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const result = await authApi.changePassword(current, next);
      onDone({ nextStep: "ENROLL_MFA", ...result });
    } catch (err) {
      setError(err.message);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AuthLayout heading="Choose a new password" sub="You must set your own password before continuing.">
      <form className="login-form" onSubmit={handleSubmit} noValidate>
        {error && (
          <div className="login-error" role="alert">
            {error}
          </div>
        )}

        <div className="form-group">
          <label htmlFor="cp-current">Current or temporary password</label>
          <input
            id="cp-current"
            type="password"
            autoComplete="current-password"
            autoFocus
            maxLength={128}
            value={current}
            onChange={(e) => setCurrent(e.target.value)}
          />
        </div>

        <div className="form-group">
          <label htmlFor="cp-new">New password</label>
          <input
            id="cp-new"
            type="password"
            autoComplete="new-password"
            maxLength={128}
            aria-describedby="cp-rules"
            value={next}
            onChange={(e) => setNext(e.target.value)}
          />
        </div>

        <ul id="cp-rules" className="policy-list">
          {checks.map((c) => (
            <li key={c.label} className={c.ok ? "policy-ok" : undefined}>
              <span aria-hidden="true">{c.ok ? "✓" : "○"}</span> {c.label}
              <span className="sr-only">{c.ok ? " (met)" : " (not met)"}</span>
            </li>
          ))}
        </ul>

        <div className="form-group">
          <label htmlFor="cp-confirm">Confirm new password</label>
          <input
            id="cp-confirm"
            type="password"
            autoComplete="new-password"
            maxLength={128}
            value={confirm}
            onChange={(e) => setConfirm(e.target.value)}
          />
          {confirm && !matches && <span className="login-field-error">Passwords do not match.</span>}
        </div>

        <button type="submit" className="login-submit" disabled={submitting || !valid}>
          {submitting ? "Saving…" : "Save password"}
        </button>
      </form>
    </AuthLayout>
  );
}
