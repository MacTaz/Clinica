const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? "/api";

/**
 * Thin fetch wrapper — every screen goes through this (via the api/*.js
 * files), never through a raw fetch() call, so the base URL and error
 * handling stay in one place. Throws an Error with the backend's message
 * (see the Errors section of docs/API_CONTRACT.md) on non-2xx responses.
 */
let onUnauthorized = () => {};
export const setUnauthorizedHandler = (fn) => {
  onUnauthorized = fn;
};

let onSessionExpiry = () => {};
export const setSessionExpiryHandler = (fn) => {
  onSessionExpiry = fn;
};

function csrfToken() {
  return document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1];
}

async function request(path, options = {}) {
  const headers = { "Content-Type": "application/json", ...options.headers };
  const token = csrfToken();
  if (token && options.method && options.method !== "GET") {
    headers["X-XSRF-TOKEN"] = decodeURIComponent(token);
  }
  const response = await fetch(`${BASE_URL}${path}`, {
    ...options,
    headers,
    credentials: "include",
  });

  const expires = response.headers.get("X-Session-Expires-At");
  if (expires) onSessionExpiry(expires, response.headers.get("Date"));

  // Auth endpoints report their own 401s (wrong password, no session yet).
  if (response.status === 401 && !path.startsWith("/auth/")) onUnauthorized();

  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.message ?? `Request failed: ${response.status}`);
  }

  if (response.status === 204) return null;
  return response.json();
}

export const api = {
  get: (path) => request(path),
  post: (path, body) => request(path, { method: "POST", body: JSON.stringify(body) }),
  put: (path, body) => request(path, { method: "PUT", body: JSON.stringify(body) }),
  patch: (path, body) => request(path, { method: "PATCH", ...(body ? { body: JSON.stringify(body) } : {}) }),
  del: (path) => request(path, { method: "DELETE" }),
};
