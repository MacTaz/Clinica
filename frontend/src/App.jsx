import { useState } from "react";
import { useAuth } from "./auth/AuthContext.jsx";
import NavBar, { ROLE_SCREENS } from "./components/NavBar.jsx";
import SessionWarning from "./components/SessionWarning.jsx";
import LoadingSpinner from "./components/LoadingSpinner.jsx";
import DashboardScreen from "./screens/dashboard/DashboardScreen.jsx";
import PatientDirectory from "./screens/patients/PatientDirectory.jsx";
import DoctorDirectory from "./screens/doctors/DoctorDirectory.jsx";
import AppointmentList from "./screens/appointments/AppointmentList.jsx";
import PaymentsScreen from "./screens/payments/PaymentsScreen.jsx";
import UsersScreen from "./screens/admin/UsersScreen.jsx";
import AuditLogScreen from "./screens/admin/AuditLogScreen.jsx";
import LoginScreen from "./screens/auth/LoginScreen.jsx";
import ChangePasswordScreen from "./screens/auth/ChangePasswordScreen.jsx";
import SetupAuthenticatorScreen from "./screens/auth/SetupAuthenticatorScreen.jsx";
import VerifyCodeScreen from "./screens/auth/VerifyCodeScreen.jsx";

const SCREENS = {
  dashboard: DashboardScreen,
  appointments: AppointmentList,
  patients: PatientDirectory,
  doctors: DoctorDirectory,
  payments: PaymentsScreen,
  admin: UsersScreen,
  audit: AuditLogScreen,
};

export default function App() {
  const { loading, user, pending, username, notice, advance, cancelPending } = useAuth();
  const [screen, setScreen] = useState(null);

  if (loading) return <LoadingSpinner />;

  if (!user) {
    switch (pending?.nextStep) {
      case "CHANGE_PASSWORD":
        return <ChangePasswordScreen username={username} onDone={advance} />;
      case "ENROLL_MFA":
        return <SetupAuthenticatorScreen onDone={advance} />;
      case "VERIFY_MFA":
        return <VerifyCodeScreen onDone={advance} onCancel={cancelPending} />;
      default:
        return <LoginScreen onLogin={advance} notice={notice} />;
    }
  }

  // A screen the role may not open falls back to its first allowed one.
  const allowed = ROLE_SCREENS[user.role] ?? [];
  const current = allowed.includes(screen) ? screen : allowed[0];
  const ActiveScreen = SCREENS[current] ?? UsersScreen;

  return (
    <div className="app-layout">
      <SessionWarning />
      <NavBar current={current} onNavigate={setScreen} />
      <div className="app-main-area">
        <header className="app-top-header">
          <h1 className="app-header-title">Clinica Medika Office - Management System</h1>
          <p className="app-header-subtitle">
            Management system for scheduling, appointing, listing patients and doctors, and creating payments.
          </p>
        </header>
        <main className="app-content">
          <ActiveScreen />
        </main>
      </div>
    </div>
  );
}
