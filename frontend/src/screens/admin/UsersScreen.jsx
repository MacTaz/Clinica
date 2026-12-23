import { useCallback, useEffect, useState } from "react";
import { adminApi } from "../../api/admin.js";
import { useAuth } from "../../auth/AuthContext.jsx";
import LoadingSpinner from "../../components/LoadingSpinner.jsx";
import ErrorBanner from "../../components/ErrorBanner.jsx";

const ROLES = [
  { value: "RECEPTIONIST", label: "Receptionist" },
  { value: "DOCTOR", label: "Doctor" },
  { value: "ADMIN", label: "Administrator" },
];
const roleLabel = (role) => ROLES.find((r) => r.value === role)?.label ?? role;

const EMPTY_FORM = { username: "", fullName: "", role: "RECEPTIONIST", doctorId: "" };

const manila = new Intl.DateTimeFormat("en-PH", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Manila" });

const isLocked = (u) => u.lockedUntil && Date.parse(u.lockedUntil) > Date.now();

function accountStatus(u) {
  if (!u.enabled) return { label: "Disabled", cls: "status-badge-unavailable" };
  if (isLocked(u)) return { label: "Locked", cls: "status-badge-late" };
  if (u.mustChangePassword || !u.mfaEnabled) return { label: "Setup pending", cls: "status-badge-unselected" };
  return { label: "Active", cls: "status-badge-available" };
}

// Actions that change what a person can do need a second click; the server ends their session at once.
const CONFIRMS = {
  disable: {
    title: "Disable account",
    text: (u) => `${u.fullName} will be signed out and will not be able to sign in until you enable the account again.`,
    button: "Disable",
  },
  "reset-password": {
    title: "Reset password",
    text: (u) =>
      `${u.fullName} will be signed out. You will get a new temporary password to give them in person, and they must choose their own at the next sign-in.`,
    button: "Reset password",
  },
  "reset-mfa": {
    title: "Reset authenticator",
    text: (u) =>
      `${u.fullName} will be signed out and must set up their authenticator app again at the next sign-in. Use this when they lose their phone.`,
    button: "Reset authenticator",
  },
};

export default function UsersScreen() {
  const { user: me } = useAuth();
  const [users, setUsers] = useState([]);
  const [doctors, setDoctors] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [busyId, setBusyId] = useState(null);

  const [showCreate, setShowCreate] = useState(false);
  const [editTarget, setEditTarget] = useState(null); // account being edited; null while creating
  const [form, setForm] = useState(EMPTY_FORM);
  const [modalError, setModalError] = useState(null);
  const [saving, setSaving] = useState(false);

  const [confirm, setConfirm] = useState(null); // { action, user }
  const [reveal, setReveal] = useState(null); // { name, temporaryPassword }, shown once, never kept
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

  // A doctor record can back at most one account; an account being edited keeps its own.
  const linkedDoctorIds = new Set(users.map((u) => u.doctorId).filter(Boolean));
  const freeDoctors = doctors.filter((d) => !linkedDoctorIds.has(d.id) || d.id === editTarget?.doctorId);
  const needsDoctor = form.role === "DOCTOR";
  const editingSelf = editTarget?.username === me.username;
  const canSubmit =
    (editTarget || /^[A-Za-z0-9._-]{3,50}$/.test(form.username)) &&
    form.fullName.trim() &&
    (!needsDoctor || form.doctorId);
  const changesAccess =
    editTarget && (form.role !== editTarget.role || String(form.doctorId) !== String(editTarget.doctorId ?? ""));

  function openCreate() {
    setEditTarget(null);
    setForm(EMPTY_FORM);
    setModalError(null);
    setShowCreate(true);
  }

  function openEdit(target) {
    setEditTarget(target);
    setForm({
      username: target.username,
      fullName: target.fullName,
      role: target.role,
      doctorId: target.doctorId ?? "",
    });
    setModalError(null);
    setShowCreate(true);
  }

  function showPassword(name, temporaryPassword) {
    setCopied(false);
    setReveal({ name, temporaryPassword });
  }

  async function handleCreate(event) {
    event.preventDefault();
    setModalError(null);
    setSaving(true);
    try {
      if (editTarget) {
        await adminApi.updateUser(editTarget.id, {
          fullName: form.fullName.trim(),
          role: form.role,
          doctorId: needsDoctor ? Number(form.doctorId) : null,
        });
        setShowCreate(false);
        await load();
        return;
      }
      const result = await adminApi.createUser({
        username: form.username.trim(),
        fullName: form.fullName.trim(),
        role: form.role,
        doctorId: needsDoctor ? Number(form.doctorId) : null,
      });
      setShowCreate(false);
      showPassword(result.user?.fullName ?? form.fullName, result.temporaryPassword);
      load();
    } catch (err) {
      setModalError(err.message);
    } finally {
      setSaving(false);
    }
  }

  async function runAction(action, target) {
    setBusyId(target.id);
    setError(null);
    setModalError(null);
    try {
      const result = await adminApi.userAction(target.id, action);
      setConfirm(null);
      if (action === "reset-password") showPassword(target.fullName, result.temporaryPassword);
      await load();
    } catch (err) {
      // inside the confirm dialog the message belongs there, otherwise on the page
      if (confirm) setModalError(err.message);
      else setError(err.message);
    } finally {
      setBusyId(null);
    }
  }

  function onAction(action, target) {
    if (CONFIRMS[action]) {
      setModalError(null);
      setConfirm({ action, user: target });
    } else {
      runAction(action, target);
    }
  }

  async function copyPassword() {
    try {
      await navigator.clipboard.writeText(reveal.temporaryPassword);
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
            <button type="button" className="primary-btn" onClick={openCreate}>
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
                  <th>Last login</th>
                  <th>Actions</th>
                </tr>
              </thead>
              <tbody>
                {users.map((u) => {
                  const status = accountStatus(u);
                  const isSelf = u.username === me.username;
                  const busy = busyId === u.id;
                  return (
                    <tr key={u.id}>
                      <td className="cell-doctor-name">{u.fullName}</td>
                      <td>{u.username}</td>
                      <td>{roleLabel(u.role)}</td>
                      <td>
                        <span className={`status-badge ${status.cls}`}>{status.label}</span>
                      </td>
                      <td>{u.lastLoginAt ? manila.format(new Date(u.lastLoginAt)) : "Never"}</td>
                      <td>
                        {isSelf ? (
                          <div className="user-actions">
                            <button type="button" className="secondary-btn-sm" onClick={() => openEdit(u)}>
                              Edit
                            </button>
                            <span className="text-muted">This is you</span>
                          </div>
                        ) : (
                          <div className="user-actions">
                            <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => openEdit(u)}>
                              Edit
                            </button>
                            {isLocked(u) && (
                              <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => onAction("unlock", u)}>
                                Unlock
                              </button>
                            )}
                            <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => onAction("reset-password", u)}>
                              Reset password
                            </button>
                            {u.mfaEnabled && (
                              <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => onAction("reset-mfa", u)}>
                                Reset authenticator
                              </button>
                            )}
                            <button
                              type="button"
                              className="secondary-btn-sm"
                              disabled={busy}
                              onClick={() => onAction(u.enabled ? "disable" : "enable", u)}
                            >
                              {u.enabled ? "Disable" : "Enable"}
                            </button>
                          </div>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {showCreate && (
        <div className="modal-backdrop">
          <div className="modal-content" role="dialog" aria-modal="true" aria-labelledby="create-user-title">
            <div className="modal-header">
              <h3 id="create-user-title">{editTarget ? "Edit account" : "Create account"}</h3>
              <button type="button" className="modal-close-btn" aria-label="Close" onClick={() => setShowCreate(false)}>
                ✕
              </button>
            </div>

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
                  readOnly={!!editTarget}
                  value={form.username}
                  onChange={(e) => setForm({ ...form, username: e.target.value })}
                />
                <span className="login-help">
                  {editTarget ? "The username cannot be changed." : "3 to 50 letters, digits, dots, dashes or underscores."}
                </span>
              </div>

              <div className="form-group">
                <label htmlFor="nu-role">Role *</label>
                <select
                  id="nu-role"
                  value={form.role}
                  disabled={editingSelf}
                  onChange={(e) => setForm({ ...form, role: e.target.value, doctorId: "" })}
                >
                  {ROLES.map((r) => (
                    <option key={r.value} value={r.value}>
                      {r.label}
                    </option>
                  ))}
                </select>
                {editingSelf && <span className="login-help">You cannot change your own role.</span>}
                {changesAccess && (
                  <span className="login-help">Changing the role or doctor link signs this person out immediately.</span>
                )}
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
                <button type="button" className="secondary-btn" onClick={() => setShowCreate(false)}>
                  Cancel
                </button>
                <button type="submit" className="primary-btn" disabled={saving || !canSubmit}>
                  {saving ? "Saving…" : editTarget ? "Save changes" : "Create account"}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {confirm && (
        <div className="modal-backdrop">
          <div className="modal-content" role="alertdialog" aria-modal="true" aria-labelledby="confirm-title" aria-describedby="confirm-text">
            <div className="modal-header">
              <h3 id="confirm-title">{CONFIRMS[confirm.action].title}</h3>
              <button type="button" className="modal-close-btn" aria-label="Close" onClick={() => setConfirm(null)}>
                ✕
              </button>
            </div>
            {modalError && <ErrorBanner message={modalError} />}
            <p id="confirm-text" className="login-sub">
              {CONFIRMS[confirm.action].text(confirm.user)}
            </p>
            <div className="modal-actions">
              <button type="button" className="secondary-btn" onClick={() => setConfirm(null)}>
                Cancel
              </button>
              <button
                type="button"
                className="primary-btn"
                autoFocus
                disabled={busyId === confirm.user.id}
                onClick={() => runAction(confirm.action, confirm.user)}
              >
                {CONFIRMS[confirm.action].button}
              </button>
            </div>
          </div>
        </div>
      )}

      {reveal && (
        <div className="modal-backdrop">
          <div className="modal-content" role="dialog" aria-modal="true" aria-labelledby="reveal-title">
            <div className="modal-header">
              <h3 id="reveal-title">Temporary password</h3>
            </div>
            <div className="login-form">
              <p className="login-sub">
                Give this to <strong>{reveal.name}</strong> in person. It is shown only once. They must choose their own
                password at the next sign-in{" "}
                and set up an authenticator if they have not yet.
              </p>
              <input
                className="secret-field"
                type="text"
                readOnly
                aria-label="Temporary password"
                value={reveal.temporaryPassword}
                onFocus={(e) => e.target.select()}
              />
              <div className="modal-actions">
                <button type="button" className="secondary-btn" onClick={copyPassword}>
                  {copied ? "Copied" : "Copy"}
                </button>
                <button type="button" className="primary-btn" onClick={() => setReveal(null)}>
                  Done
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </>
  );
}
