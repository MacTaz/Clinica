import { useEffect, useState } from "react";
import { adminApi } from "../../api/admin.js";
import LoadingSpinner from "../../components/LoadingSpinner.jsx";
import ErrorBanner from "../../components/ErrorBanner.jsx";

const PAGE_SIZE = 25;

// The events the system records today (docs/SECURITY_SPEC.md 7.2).
const ACTIONS = [
  "AUTH_LOGIN_PASSWORD_OK",
  "AUTH_LOGIN_FAILED",
  "AUTH_MFA_OK",
  "AUTH_MFA_FAILED",
  "AUTH_LOGOUT",
  "SESSION_IDLE_TIMEOUT",
  "SESSION_ABSOLUTE_TIMEOUT",
  "ACCOUNT_LOCKED",
  "ACCOUNT_UNLOCKED",
  "PASSWORD_CHANGED",
  "MFA_ENROLLED",
  "ACCESS_DENIED",
  "UNAUTHENTICATED_REQUEST",
  "USER_CREATED",
  "USER_UPDATED",
  "USER_DISABLED",
  "USER_ENABLED",
  "ROLE_CHANGED",
  "DOCTOR_LINK_CHANGED",
  "PASSWORD_RESET_BY_ADMIN",
  "MFA_RESET_BY_ADMIN",
  "AUDIT_LOG_VIEWED",
  "AUDIT_CHAIN_VERIFIED",
];

const OUTCOME_CLASS = {
  SUCCESS: "status-badge-available",
  FAILURE: "status-badge-late",
  DENIED: "status-badge-unavailable",
};

const manila = new Intl.DateTimeFormat("en-PH", { dateStyle: "medium", timeStyle: "medium", timeZone: "Asia/Manila" });

const EMPTY_FILTERS = { from: "", to: "", actor: "", action: "" };

// Dates are picked as Manila calendar days; "to" includes the whole chosen day.
function toQuery(filters, page) {
  const params = new URLSearchParams({ page, size: PAGE_SIZE });
  if (filters.from) params.set("from", new Date(`${filters.from}T00:00:00+08:00`).toISOString());
  if (filters.to) {
    const end = new Date(`${filters.to}T00:00:00+08:00`);
    end.setDate(end.getDate() + 1);
    params.set("to", end.toISOString());
  }
  if (filters.actor.trim()) params.set("actor", filters.actor.trim());
  if (filters.action) params.set("action", filters.action);
  return params.toString();
}

function describe(details) {
  if (!details) return "";
  return Object.entries(details)
    .map(([key, value]) => `${key}: ${Array.isArray(value) ? value.join(", ") : value}`)
    .join("; ");
}

export default function AuditLogScreen() {
  const [draft, setDraft] = useState(EMPTY_FILTERS);
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const [verifying, setVerifying] = useState(false);
  const [verification, setVerification] = useState(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    adminApi
      .listAuditLogs(toQuery(filters, page))
      .then((result) => {
        if (cancelled) return;
        setData(result);
        setError(null);
      })
      .catch((err) => !cancelled && setError(err.message))
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [filters, page]);

  function applyFilters(event) {
    event.preventDefault();
    setPage(0);
    setFilters(draft);
  }

  function clearFilters() {
    setDraft(EMPTY_FILTERS);
    setPage(0);
    setFilters(EMPTY_FILTERS);
  }

  async function verifyChain() {
    setVerifying(true);
    setVerification(null);
    try {
      setVerification(await adminApi.verifyAuditChain());
    } catch (err) {
      setError(err.message);
    } finally {
      setVerifying(false);
    }
  }

  const totalPages = data?.totalPages ?? 0;

  return (
    <>
      {error && <ErrorBanner message={error} />}

      <div className="dash-card">
        <div className="dash-card-header">
          <div className="dash-card-header-left">
            <h3 className="dash-card-title">Audit log</h3>
            <span className="section-subtext">
              Security events, newest first. Entries cannot be edited or deleted. Opening this page is recorded too.
            </span>
          </div>
          <div className="dash-card-header-actions">
            <button type="button" className="secondary-btn" disabled={verifying} onClick={verifyChain}>
              {verifying ? "Verifying…" : "Verify chain"}
            </button>
          </div>
        </div>

        {verification && (
          <div className={verification.valid ? "audit-ok" : "login-error"} role="status">
            {verification.valid
              ? `The log is intact: ${verification.checked} entries checked, none altered or missing.`
              : `The log was tampered with. ${verification.reason}${
                  verification.firstBrokenId ? ` First broken entry: #${verification.firstBrokenId}.` : ""
                }`}
          </div>
        )}

        <form className="audit-filters" onSubmit={applyFilters}>
          <div className="form-group">
            <label htmlFor="af-from">From</label>
            <input id="af-from" type="date" value={draft.from} max={draft.to || undefined}
              onChange={(e) => setDraft({ ...draft, from: e.target.value })} />
          </div>
          <div className="form-group">
            <label htmlFor="af-to">To</label>
            <input id="af-to" type="date" value={draft.to} min={draft.from || undefined}
              onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
          </div>
          <div className="form-group">
            <label htmlFor="af-actor">Username</label>
            <input id="af-actor" type="text" maxLength={50} placeholder="Exact username" value={draft.actor}
              onChange={(e) => setDraft({ ...draft, actor: e.target.value })} />
          </div>
          <div className="form-group">
            <label htmlFor="af-action">Event</label>
            <select id="af-action" value={draft.action} onChange={(e) => setDraft({ ...draft, action: e.target.value })}>
              <option value="">All events</option>
              {ACTIONS.map((a) => (
                <option key={a} value={a}>
                  {a}
                </option>
              ))}
            </select>
          </div>
          <div className="audit-filter-actions">
            <button type="submit" className="primary-btn">
              Apply
            </button>
            <button type="button" className="secondary-btn" onClick={clearFilters}>
              Clear
            </button>
          </div>
        </form>

        {loading && !data ? (
          <LoadingSpinner />
        ) : data?.content.length === 0 ? (
          <p className="empty-notice">No entries match these filters.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Time (Manila)</th>
                  <th>User</th>
                  <th>Event</th>
                  <th>Target</th>
                  <th>Outcome</th>
                  <th>Details</th>
                  <th>IP address</th>
                </tr>
              </thead>
              <tbody>
                {data?.content.map((row) => (
                  <tr key={row.id}>
                    <td>{manila.format(new Date(row.occurredAt))}</td>
                    <td>
                      {row.actorUsername ?? <span className="text-muted">Anonymous</span>}
                      {row.actorRole && <div className="text-muted audit-sub">{row.actorRole.toLowerCase()}</div>}
                    </td>
                    <td className="audit-event">{row.action}</td>
                    <td>{row.targetType ? `${row.targetType} #${row.targetId}` : <span className="text-muted">None</span>}</td>
                    <td>
                      <span className={`status-badge ${OUTCOME_CLASS[row.outcome] ?? ""}`}>{row.outcome.toLowerCase()}</span>
                    </td>
                    <td className="audit-details">{describe(row.details)}</td>
                    <td>{row.ipAddress ?? ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {data && data.totalElements > 0 && (
          <div className="audit-pager">
            <span className="text-muted">
              Page {data.page + 1} of {totalPages}, {data.totalElements} entries
            </span>
            <div className="audit-filter-actions">
              <button type="button" className="secondary-btn" disabled={loading || page === 0} onClick={() => setPage(page - 1)}>
                Previous
              </button>
              <button type="button" className="secondary-btn" disabled={loading || page + 1 >= totalPages} onClick={() => setPage(page + 1)}>
                Next
              </button>
            </div>
          </div>
        )}
      </div>
    </>
  );
}
