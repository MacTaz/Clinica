import { useState } from "react";
import { authApi } from "../../api/auth.js";
import AuthLayout from "../../components/AuthLayout.jsx";
import CodeInput from "../../components/CodeInput.jsx";

export default function VerifyCodeScreen({ onDone, onCancel }) {
  const [code, setCode] = useState("");
  const [error, setError] = useState(null);
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(event) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      onDone(await authApi.mfaVerify(code));
    } catch (err) {
      setError(err.message);
      setCode("");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AuthLayout heading="Enter your code" sub="Open your authenticator app and enter the 6-digit code for Clinica.">
      <form className="login-form" onSubmit={handleSubmit} noValidate>
        {error && (
          <div className="login-error" role="alert">
            {error}
          </div>
        )}
        <div className="form-group">
          <label htmlFor="verify-code">6-digit code</label>
          <CodeInput id="verify-code" value={code} onChange={setCode} />
        </div>
        <button type="submit" className="login-submit" disabled={submitting || code.length !== 6}>
          {submitting ? "Verifying…" : "Verify"}
        </button>
        <button type="button" className="login-link" onClick={onCancel}>
          Back to sign in
        </button>
        <p className="login-help">Lost your phone? Ask the clinic administrator to reset your authenticator.</p>
      </form>
    </AuthLayout>
  );
}
