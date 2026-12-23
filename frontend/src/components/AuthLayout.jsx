export default function AuthLayout({ heading, sub, children }) {
  return (
    <div className="login-layout">
      <aside className="login-brand">
        <h1 className="login-brand-title">Clinica</h1>
        <p className="login-brand-text">
          Scheduling, patients and payments for the front desk, the clinic and its doctors.
        </p>
      </aside>

      <main className="login-panel">
        <div className="login-card">
          <h2 className="login-heading">{heading}</h2>
          {sub && <p className="login-sub">{sub}</p>}
          {children}
        </div>
      </main>
    </div>
  );
}
