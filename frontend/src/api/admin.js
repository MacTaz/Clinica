import { api } from "./client.js";

export const adminApi = {
  listUsers: () => api.get("/admin/users"),
  createUser: (user) => api.post("/admin/users", user),
  updateUser: (id, user) => api.put(`/admin/users/${id}`, user),
  listAuditLogs: (query) => api.get(`/admin/audit-logs?${query}`),
  verifyAuditChain: () => api.get("/admin/audit-logs/verify"),
  doctorOptions: () => api.get("/admin/doctor-options"),
  // action: "disable" | "enable" | "unlock" | "reset-password" | "reset-mfa"
  userAction: (id, action) => api.post(`/admin/users/${id}/${action}`),
};
