import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { authApi } from "../api/auth.js";
import { setSessionExpiryHandler, setUnauthorizedHandler } from "../api/client.js";

const AuthContext = createContext(null);
export const useAuth = () => useContext(AuthContext);

const EXPIRED = "Your session has expired. Please log in again.";
const channel = typeof BroadcastChannel === "undefined" ? null : new BroadcastChannel("clinica-session");

export function AuthProvider({ children }) {
  const [loading, setLoading] = useState(true);
  const [user, setUser] = useState(null);
  const [pending, setPending] = useState(null); // login result still owing a step (nextStep)
  const [username, setUsername] = useState("");
  const [notice, setNotice] = useState(null);
  const [expiresAt, setExpiresAt] = useState(null); // idle expiry, epoch ms in server time
  const clockOffset = useRef(0); // server time minus local time, ms

  const clear = useCallback((message = null) => {
    setUser(null);
    setPending(null);
    setExpiresAt(null);
    setNotice(message);
  }, []);

  const adopt = useCallback((profile) => {
    setUser(profile);
    const at = Date.parse(profile.sessionExpiresAt);
    if (!Number.isNaN(at)) setExpiresAt((prev) => prev ?? at); // the response header, when present, wins
  }, []);

  useEffect(() => {
    authApi
      .me()
      .then(adopt)
      .catch(() => {}) // no session: show login
      .finally(() => setLoading(false));
  }, [adopt]);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      clear(EXPIRED);
      channel?.postMessage({ type: "expired" });
    });
    // The server sends the idle expiry on every authenticated response; it is the source of truth.
    setSessionExpiryHandler((iso, dateHeader) => {
      const at = Date.parse(iso);
      if (Number.isNaN(at)) return;
      if (dateHeader) clockOffset.current = Date.parse(dateHeader) - Date.now() || 0;
      setExpiresAt(at);
      channel?.postMessage({ type: "expires", at });
    });
    if (!channel) return undefined;
    channel.onmessage = ({ data }) => {
      if (data === "logout") clear();
      else if (data?.type === "expired") clear(EXPIRED);
      else if (data?.type === "expires") setExpiresAt(data.at);
    };
    return () => {
      channel.onmessage = null;
    };
  }, [clear]);

  // Result of login / change-password / mfa enable / mfa verify: either another step or the signed-in profile.
  const advance = useCallback(
    (result, name) => {
      if (name) setUsername(name);
      setNotice(null);
      if (result.nextStep) {
        setPending(result);
      } else {
        setPending(null);
        adopt(result);
        // verify may not carry the timeout fields; /me does
        authApi.me().then(adopt).catch(() => {});
      }
    },
    [adopt],
  );

  const signOut = useCallback(async () => {
    try {
      await authApi.logout();
    } catch {
      // server session may already be gone; clear locally regardless
    }
    channel?.postMessage("logout");
    clear();
  }, [clear]);

  const expire = useCallback(() => {
    channel?.postMessage({ type: "expired" });
    clear(EXPIRED);
  }, [clear]);

  const value = useMemo(
    () => ({
      loading,
      user,
      pending,
      username,
      notice,
      expiresAt,
      clockOffset,
      advance,
      signOut,
      expire,
      keepAlive: authApi.keepalive,
      cancelPending: () => clear(),
    }),
    [loading, user, pending, username, notice, expiresAt, advance, signOut, expire, clear],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
