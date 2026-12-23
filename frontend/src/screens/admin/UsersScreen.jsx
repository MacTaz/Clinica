import { useCallback, useEffect, useState } from "react";
import { adminApi } from "../../api/admin.js";
import LoadingSpinner from "../../components/LoadingSpinner.jsx";
import ErrorBanner from "../../components/ErrorBanner.jsx";

const ROLES = [
  { value: "RECEPTIONIST", label: "Receptionist" },
  { value: "DOCTOR", label: "Doctor" },
  { value: "ADMIN", label: "Administrator" },
];
const roleLabel = (role) => ROLES.find((r) => r.value === role)?.label ?? role;

const EMPTY_FORM = { username: "", fullName: "", role: "RECEPTIONIST", doctorId: "" };

function accountStatus(u) {
  if (!u.enabled) return { label: "Disabled", cls: "status-badge-unavailable" };
  if (u.lockedUntil && Date.parse(u.lockedUntil) > Date.now()) return { label: "Locked", cls: "status-badge-late" };
  if (u.mustChangePassword || !u.mfaEnabled) return { label: "Setup pending", cls: "status-badge-unselected" };
  return { label: "Active", cls: "status-badge-available" };
}

export default function UsersScreen() {
  const [users, setUsers] = useState([]);
  const [doctors, setDoctors] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const [showModal, setShowModal] = useState(false);
  const [form, setForm] = useState(EMPTY_FORM);
  const [modalError, setModalError] = useState(null);
  const [saving, setSaving] = useState(false);
  const [created, setCreated] = useState(null); // { user, temporaryPassword }, shown once
  const [copied, setCopied] = useState(false);

  const load = useCallback(async () => {
    try {
      const [userList, doctorList] = await Promise.all([adminApi.listUsers(), adminApi.doctorOptions()]);
      setUsers(userList);
      setDoctors(doctorList);
      setError(null);
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  // A doctor record can back at most one account.
  const linkedDoctorIds = new Set(users.map((u) => u.doctorId).filter(Boolean));
  const freeDoctors = doctors.filter((d) => !linkedDoctorIds.has(d.id));
  const needsDoctor = form.role === "DOCTOR";
  const canSubmit =
    /^[A-Za-z0-9._-]{3,50}$/.test(form.username) && form.fullName.trim() && (!needsDoctor || form.doctorId);

  function openModal() {
    setForm(EMPTY_FORM);
    setModalError(null);
    setCreated(null);
    setCopied(false);
    setShowModal(true);
  }

  function closeModal() {
    setShowModal(false);
    setCreated(null); // the temporary password is not kept anywhere
  }

  async function handleCreate(event) {
    event.preventDefault();
    setModalError(null);
    setSaving(true);
    try {
      const result = await adminApi.createUser({
        username: form.username.trim(),
        fullName: form.fullName.trim(),
        role: form.role,
        doctorId: needsDoctor ? Number(form.doctorId) : null,
      });
      setCreated(result);
      load();
    } catch (err) {
      setModalError(err.message);
    } finally {
      setSaving(false);
    }
  }

  async function copyPassword() {
    try {
      await navigator.clipboard.writeText(created.temporaryPassword);
      setCopied(true);
    } catch {
      setCopied(false); // clipboard blocked: the password is selectable on screen
    }
  }

  if (loading) return <LoadingSpinner />;

  return (
    <>
      {error && <ErrorBanner message={error} />}

      <div className="dash-card">
        <div className="dash-card-header">
          <div className="dash-card-header-left">
            <h3 className="dash-card-title">User accounts</h3>
            <span className="section-subtext">Staff who can sign in to Clinica</span>
          </div>
          <div className="dash-card-header-actions">
            <button type="button" className="primary-btn" onClick={openModal}>
              + Create account
            </button>
          </div>
        </div>

        {users.length === 0 ? (
          <p className="empty-notice">No accounts yet.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Name</th>
                  <th>Username</th>
                  <th>Role</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {users.map((u) => {
                  const status = accountStatus(u);
                  return (
                    <tr key={u.id}>
                      <td className="cell-doctor-name">{u.fullName}</td>
                      <td>{u.username}</td>
                      <td>{roleLabel(u.role)}</td>
                      <td>
                        <span className={`status-badge ${status.cls}`}>{status.label}</span>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {showModal && (
        <div className="modal-backdrop">
          <div className="modal-content" role="dialog" aria-modal="true" aria-labelledby="create-user-title">
            <div className="modal-header">
              <h3 id="create-user-title">{created ? "Account created" : "Create account"}</h3>
              <button type="button" className="modal-close-btn" aria-label="Close" onClick={closeModal}>
                ✕
              </button>
            </div>

            {created ? (
              <div className="login-form">
                <p className="login-sub">
                  Give this temporary password to <strong>{created.user?.fullName ?? form.fullName}</strong> in person.
                  It is shown only once. They must choose their own password and set up an authenticator at first
                  sign-in.
                </p>
                <input
                  className="secret-field"
                  type="text"
                  readOnly
                  aria-label="Temporary password"
                  value={created.temporaryPassword}
                  onFocus={(e) => e.target.select()}
                />
                <div className="modal-actions">
                  <button type="button" className="secondary-btn" onClick={copyPassword}>
                    {copied ? "Copied" : "Copy"}
                  </button>
                  <button type="button" className="primary-btn" onClick={closeModal}>
                    Done
                  </button>
                </div>
              </div>
            ) : (
              <form className="login-form" onSubmit={handleCreate}>
                {modalError && <ErrorBanner message={modalError} />}

                <div className="form-group">
                  <label htmlFor="nu-fullname">Full name *</label>
                  <input
                    id="nu-fullname"
                    required
                    autoFocus
                    maxLength={100}
                    value={form.fullName}
                    onChange={(e) => setForm({ ...form, fullName: e.target.value })}
                  />
                </div>

                <div className="form-group">
                  <label htmlFor="nu-username">Username *</label>
                  <input
                    id="nu-username"
                    required
                    maxLength={50}
                    autoComplete="off"
                    value={form.username}
                    onChange={(e) => setForm({ ...form, username: e.target.value })}
                  />
                  <span className="login-help">3 to 50 letters, digits, dots, dashes or underscores.</span>
                </div>

                <div className="form-group">
                  <label htmlFor="nu-role">Role *</label>
                  <select
                    id="nu-role"
                    value={form.role}
                    onChange={(e) => setForm({ ...form, role: e.target.value, doctorId: "" })}
                  >
                    {ROLES.map((r) => (
                      <option key={r.value} value={r.value}>
                        {r.label}
                      </option>
                    ))}
                  </select>
                </div>

                {needsDoctor && (
                  <div className="form-group">
                    <label htmlFor="nu-doctor">Doctor record *</label>
                    <select
                      id="nu-doctor"
                      value={form.doctorId}
                      onChange={(e) => setForm({ ...form, doctorId: e.target.value })}
                    >
                      <option value="">Select a doctor</option>
                      {freeDoctors.map((d) => (
                        <option key={d.id} value={d.id}>
                          {d.name}
                        </option>
                      ))}
                    </select>
                    {freeDoctors.length === 0 && (
                      <span className="login-help">Every doctor already has an account, or none are registered.</span>
                    )}
                  </div>
                )}

                <div className="modal-actions">
                  <button type="button" className="secondary-btn" onClick={closeModal}>
                    Cancel
                  </button>
                  <button type="submit" className="primary-btn" disabled={saving || !canSubmit}>
                    {saving ? "Creating…" : "Create account"}
                  </button>
                </div>
              </form>
            )}
          </div>
        </div>
      )}
    </>
  );
}
