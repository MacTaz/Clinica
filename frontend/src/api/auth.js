import { api } from "./client.js";

export const authApi = {
  me: () => api.get("/auth/me"),
  keepalive: () => api.post("/auth/keepalive"),
  logout: () => api.post("/auth/logout"),
  csrf: () => api.get("/auth/csrf"),
  login: (username, password) => api.post("/auth/login", { username, password }),
  changePassword: (currentPassword, newPassword) =>
    api.post("/auth/change-password", { currentPassword, newPassword }),
  mfaSetup: () => api.get("/auth/mfa/setup"),
  mfaEnable: (code) => api.post("/auth/mfa/enable", { code }),
  mfaVerify: (code) => api.post("/auth/mfa/verify", { code }),
};
