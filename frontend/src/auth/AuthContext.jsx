import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { authApi } from "../api/auth.js";
import { setUnauthorizedHandler } from "../api/client.js";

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

  const clear = useCallback((message = null) => {
    setUser(null);
    setPending(null);
    setNotice(message);
  }, []);

  useEffect(() => {
    authApi
      .me()
      .then(setUser)
      .catch(() => {}) // no session: show login
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(() => clear(EXPIRED));
    if (!channel) return undefined;
    channel.onmessage = (e) => e.data === "logout" && clear();
    return () => {
      channel.onmessage = null;
    };
  }, [clear]);

  // Result of login / change-password / mfa enable / mfa verify: either another step or the signed-in profile.
  const advance = useCallback((result, name) => {
    if (name) setUsername(name);
    setNotice(null);
    if (result.nextStep) {
      setPending(result);
    } else {
      setPending(null);
      setUser(result);
    }
  }, []);

  const signOut = useCallback(async () => {
    try {
      await authApi.logout();
    } catch {
      // server session may already be gone; clear locally regardless
    }
    channel?.postMessage("logout");
    clear();
  }, [clear]);

  const value = useMemo(
    () => ({ loading, user, pending, username, notice, advance, signOut, cancelPending: () => clear() }),
    [loading, user, pending, username, notice, advance, signOut, clear],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
