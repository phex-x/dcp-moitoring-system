import {
  createContext,
  useContext,
  useEffect,
  useState,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import {
  getSession,
  subscribeSession,
  restoreSession,
  loginSession,
  logoutSession,
  type Role,
  type User,
} from "./api";
type Auth = {
  user: User | null;
  roles: Role[];
  ready: boolean;
  hasRole: (...roles: Role[]) => boolean;
  login: (username: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
};
const Context = createContext<Auth | null>(null);
export function AuthProvider({ children }: { children: ReactNode }) {
  const user = useSyncExternalStore(subscribeSession, getSession, getSession);
  const [ready, setReady] = useState(false);
  useEffect(() => {
    let mounted = true;
    restoreSession().finally(() => {
      if (mounted) setReady(true);
    });
    return () => {
      mounted = false;
    };
  }, []);
  const roles = user?.roles ?? [];
  return (
    <Context.Provider
      value={{
        user,
        roles,
        ready,
        hasRole: (...allowed) => allowed.some((role) => roles.includes(role)),
        login: loginSession,
        logout: logoutSession,
      }}
    >
      {children}
    </Context.Provider>
  );
}
export function useAuth() {
  const auth = useContext(Context);
  if (!auth) throw new Error("AuthProvider отсутствует");
  return auth;
}
