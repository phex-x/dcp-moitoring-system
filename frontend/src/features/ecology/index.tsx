import type { AppRoute } from "../../shared/routes";
import { SourcesPage, CatalogPage } from "./Catalog";
import {
  AnalysisOverviewPage,
  DuplicatesPage,
  DarkDataPage,
  QualityPage,
} from "./Analysis";
import { MetricsPage, RecommendationsPage } from "./Metrics";
import { RetentionPage } from "./Retention";
import "./ecology.css";

export const ecologyRoutes: AppRoute[] = [
  {
    path: "/ecology/sources",
    label: "Источники данных",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: SourcesPage,
  },
  {
    path: "/ecology/catalog",
    label: "Каталог данных",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: CatalogPage,
  },
  {
    path: "/ecology/analysis",
    label: "Анализ данных",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: AnalysisOverviewPage,
  },
  {
    path: "/ecology/duplicates",
    label: "Дубликаты и версии",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: DuplicatesPage,
  },
  {
    path: "/ecology/dark-data",
    label: "Тёмные данные",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: DarkDataPage,
  },
  {
    path: "/ecology/quality",
    label: "Качество данных",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "AUDITOR"],
    component: QualityPage,
  },
  {
    path: "/ecology",
    label: "Экологические метрики",
    group: "Экология",
    component: MetricsPage,
  },
  {
    path: "/ecology/recommendations",
    label: "Рекомендации",
    group: "Экология",
    component: RecommendationsPage,
  },
  {
    path: "/ecology/retention",
    label: "Политики хранения",
    group: "Экология",
    roles: ["ADMIN", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR"],
    component: RetentionPage,
  },
];
