import type { AppRoute } from "../../shared/routes";
import { Dashboard } from "./Dashboard";
import { Infrastructure } from "./Infrastructure";
import { Measurements } from "./Measurements";
import "./monitoring.css";

export const monitoringRoutes: AppRoute[] = [
  {
    path: "/dashboard",
    label: "Обзор",
    group: "Мониторинг",
    component: Dashboard,
  },
  {
    path: "/data-centers",
    label: "ЦОД",
    group: "Мониторинг",
    roles: ["ADMIN", "STORAGE_ADMIN", "AUDITOR"],
    component: () => <Infrastructure kind="data-centers" />,
  },
  {
    path: "/racks",
    label: "Стойки",
    group: "Мониторинг",
    roles: ["ADMIN", "STORAGE_ADMIN", "AUDITOR"],
    component: () => <Infrastructure kind="racks" />,
  },
  {
    path: "/servers",
    label: "Серверы",
    group: "Мониторинг",
    roles: ["ADMIN", "STORAGE_ADMIN", "AUDITOR"],
    component: () => <Infrastructure kind="servers" />,
  },
  {
    path: "/sources",
    label: "Источники измерений",
    group: "Мониторинг",
    roles: ["ADMIN", "STORAGE_ADMIN", "AUDITOR"],
    component: () => <Infrastructure kind="sources" />,
  },
  {
    path: "/measurements",
    label: "Измерения",
    group: "Мониторинг",
    roles: ["ADMIN", "STORAGE_ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: Measurements,
  },
];
