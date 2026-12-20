import type { ComponentType } from "react";
import type { Role } from "./api";
export type AppRoute = {
  path: string;
  label: string;
  group: string;
  roles?: Role[];
  component: ComponentType;
};
