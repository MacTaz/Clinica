import { api } from "./client.js";

export const adminApi = {
  listUsers: () => api.get("/admin/users"),
  createUser: (user) => api.post("/admin/users", user),
  doctorOptions: () => api.get("/admin/doctor-options"),
};
