import { useEffect, useState } from "react";
import { QRCodeSVG } from "qrcode.react";
import { authApi } from "../../api/auth.js";
import AuthLayout from "../../components/AuthLayout.jsx";
import CodeInput from "../../components/CodeInput.jsx";

export default function SetupAuthenticatorScreen({ onDone }) {
  const [setup, setSetup] = useState(null);
  const [code, setCode] = useState("");
  const [error, setError] = useState(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    let cancelled = false;
    authApi
      .mfaSetup()
      .then((data) => !cancelled && setSetup(data))
      .catch((err) => !cancelled && setError(err.message));
    return () => {
      cancelled = true;
    };
  }, []);

  async function handleSubmit(event) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      onDone({ nextStep: "VERIFY_MFA", ...(await authApi.mfaEnable(code)) });
    } catch (err) {
      setError(err.message);
      setCode("");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AuthLayout
      heading="Set up your authenticator"
      sub="Scan the code with an authenticator app, then enter the 6-digit code it shows."
    >
      <form className="login-form" onSubmit={handleSubmit} noValidate>
        {error && (
          <div className="login-error" role="alert">
            {error}
          </div>
        )}

        {setup && (
          <>
            <div className="qr-box">
              <QRCodeSVG value={setup.otpauthUri} size={176} marginSize={2} title="Authenticator QR code" />
            </div>
            <div className="form-group">
              <label htmlFor="mfa-secret">Or enter this key manually</label>
              <input id="mfa-secret" type="text" readOnly value={setup.secret} className="secret-field" />
            </div>
            <div className="form-group">
              <label htmlFor="mfa-code">6-digit code</label>
              <CodeInput id="mfa-code" value={code} onChange={setCode} />
            </div>
            <button type="submit" className="login-submit" disabled={submitting || code.length !== 6}>
              {submitting ? "Confirming…" : "Confirm and continue"}
            </button>
          </>
        )}
        {!setup && !error && <p className="login-help">Preparing your setup key…</p>}
      </form>
    </AuthLayout>
  );
}
