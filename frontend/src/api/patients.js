import { api } from "./client.js";

export function registerPatient(patient) {
  return api.post("/patients", patient);
}

export function getPatients(archived = false) {
  return api.get(archived ? "/patients?archived=true" : "/patients");
}

export function addMedicalHistory(patientId, entry) {
  return api.post(`/patients/${patientId}/history`, { entry });
}

export function updatePatient(patientId, patient) {
  return api.put(`/patients/${patientId}`, patient);
}

// Patients are archived, never deleted (docs/SECURITY_SPEC.md 8.2).
export function archivePatient(patientId) {
  return api.patch(`/patients/${patientId}/archive`);
}

export function restorePatient(patientId) {
  return api.patch(`/patients/${patientId}/restore`);
}

export function setMedicalBackground(patientId, background) {
  return api.put(`/patients/${patientId}/medical-background`, { background });
}

