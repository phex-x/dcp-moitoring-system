import { useState } from "react";
import {
  Link,
  Navigate,
  NavLink,
  Route,
  Routes,
  useLocation,
} from "react-router-dom";
import { Box, Drawer, IconButton } from "@mui/material";
import { useAuth } from "./shared/auth";
import { Button, Card, Loading, PageHeader } from "./shared/ui";
import type { AppRoute } from "./shared/routes";
import { monitoringRoutes } from "./features/monitoring";
import { ecologyRoutes } from "./features/ecology";
import { Login } from "./features/auth/Login";
import { Admin } from "./features/admin/Admin";
import { Audit } from "./features/audit/Audit";
import { About } from "./features/about/About";
const routes: AppRoute[] = [
  ...monitoringRoutes,
  ...ecologyRoutes,
  {
    path: "/audit",
    label: "Журнал аудита",
    group: "Управление",
    roles: ["ADMIN", "AUDITOR"],
    component: Audit,
  },
  {
    path: "/admin",
    label: "Пользователи",
    group: "Управление",
    roles: ["ADMIN"],
    component: Admin,
  },
  {
    path: "/about",
    label: "О проекте и авторе",
    group: "Управление",
    component: About,
  },
];
const roleNames: Record<string, string> = {
  ADMIN: "Администратор",
  STORAGE_ADMIN: "Администратор хранения",
  DATA_STEWARD: "Распорядитель данных",
  AUDITOR: "Аудитор",
  USER: "Пользователь",
};
function Brand() {
  return (
    <div className="brand">
      <div className="brand-symbol">
        <span />
        <span />
        <span />
      </div>
      <div>
        <strong>
          DCP<span> / </span>Energy
        </strong>
        <small>МОНИТОРИНГ ЦОД</small>
      </div>
    </div>
  );
}
function Sidebar({ close }: { close?: () => void }) {
  const auth = useAuth();
  const allowed = routes.filter(
    (route) => !route.roles || auth.hasRole(...route.roles),
  );
  return (
    <aside className="sidebar">
      <Brand />
      <nav aria-label="Разделы">
        {["Мониторинг", "Экология", "Управление"].map((group) => {
          const items = allowed.filter((route) => route.group === group);
          return (
            items.length > 0 && (
              <div className="nav-group" key={group}>
                <div className="nav-label">{group}</div>
                {items.map((route) => (
                  <NavLink
                    key={route.path}
                    to={route.path}
                    end
                    onClick={close}
                    className={({ isActive }) =>
                      "nav-item" + (isActive ? " active" : "")
                    }
                  >
                    <span className="nav-indicator" />
                    {route.label}
                  </NavLink>
                ))}
              </div>
            )
          );
        })}
      </nav>
      <div className="sidebar-foot">DCP Energy Monitoring System</div>
    </aside>
  );
}
function Shell() {
  const auth = useAuth();
  const location = useLocation();
  const [drawer, setDrawer] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);
  const current = routes.find((route) => route.path === location.pathname);
  const logout = async () => {
    setLoggingOut(true);
    try {
      await auth.logout();
    } finally {
      setLoggingOut(false);
    }
  };
  return (
    <Box className="shell">
      <div className="desktop-sidebar">
        <Sidebar />
      </div>
      <Drawer
        open={drawer}
        onClose={() => setDrawer(false)}
        sx={{
          display: { md: "none" },
          "& .MuiDrawer-paper": {
            background: "#133d34",
            color: "#fff",
            width: 260,
          },
        }}
      >
        <Sidebar close={() => setDrawer(false)} />
      </Drawer>
      <div className="workspace">
        <header className="topbar">
          <div className="topbar-left">
            <IconButton
              className="mobile-menu"
              onClick={() => setDrawer(true)}
              aria-label="Открыть меню"
            >
              <span className="hamburger">☰</span>
            </IconButton>
            <span className="breadcrumb">
              {current?.group ?? "Система"}
              <span className="breadcrumb-slash"> / </span>
              {current?.label ?? "Обзор"}
            </span>
          </div>
          <div className="account">
            <span className="avatar">
              {auth.user?.username.slice(0, 1).toUpperCase()}
            </span>
            <div className="account-info">
              <strong>{auth.user?.username}</strong>
              <small>
                {auth.roles.map((role) => roleNames[role]).join(" · ")}
              </small>
            </div>
            <Button variant="ghost" onClick={logout} disabled={loggingOut}>
              Выйти
            </Button>
          </div>
        </header>
        <main className="content">
          <Routes>
            <Route path="/" element={<Navigate to="/dashboard" replace />} />
            {routes.map((route) => (
              <Route
                key={route.path}
                path={route.path}
                element={
                  !route.roles || auth.hasRole(...route.roles) ? (
                    <route.component />
                  ) : (
                    <>
                      <PageHeader
                        title="Доступ ограничен"
                        description="Недостаточно прав для просмотра этого раздела."
                      />
                      <Card>
                        <Link to="/dashboard">Вернуться на дашборд</Link>
                      </Card>
                    </>
                  )
                }
              />
            ))}
            <Route
              path="*"
              element={
                <>
                  <PageHeader title="Страница не найдена" />
                  <Card>
                    <Link to="/dashboard">Вернуться на дашборд</Link>
                  </Card>
                </>
              }
            />
          </Routes>
        </main>
      </div>
    </Box>
  );
}
export default function App() {
  const { user, ready } = useAuth();
  const location = useLocation();
  if (!ready)
    return (
      <div className="session-loading">
        <Loading />
      </div>
    );
  if (!user)
    return location.pathname === "/login" ? (
      <Login />
    ) : (
      <Navigate to="/login" replace state={{ from: location.pathname }} />
    );
  if (location.pathname === "/login")
    return <Navigate to="/dashboard" replace />;
  return <Shell />;
}
