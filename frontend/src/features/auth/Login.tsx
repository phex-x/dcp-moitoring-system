import { useState, type FormEvent } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { api } from "../../shared/api";
import { useAuth } from "../../shared/auth";
import { Button, Field, ErrorNotice, Notice } from "../../shared/ui";
export function Login() {
  const auth = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [register, setRegister] = useState(false);
  const [username, setUsername] = useState(""),
    [password, setPassword] = useState(""),
    [email, setEmail] = useState(""),
    [firstName, setFirstName] = useState(""),
    [lastName, setLastName] = useState("");
  const [pending, setPending] = useState(false),
    [error, setError] = useState<unknown>(null),
    [success, setSuccess] = useState(false);
  async function submit(e: FormEvent) {
    e.preventDefault();
    setPending(true);
    setError(null);
    setSuccess(false);
    try {
      if (register) {
        await api("/api/v1/auth/register", {
          method: "POST",
          body: { username, email, password, firstName, lastName },
        });
        setRegister(false);
        setPassword("");
        setSuccess(true);
      } else {
        await auth.login(username, password);
        setPassword("");
        const path = (location.state as { from?: string } | null)?.from;
        navigate(
          path && path.startsWith("/") && path !== "/login"
            ? path
            : "/dashboard",
          { replace: true },
        );
      }
    } catch (err) {
      setError(err);
    } finally {
      setPending(false);
    }
  }
  return (
    <div className="login-screen">
      <div className="login-intro">
        <div className="login-brand">
          <div className="brand-symbol">
            <span />
            <span />
            <span />
          </div>
          DCP Energy
        </div>
        <div className="login-headline">
          <h1>Мониторинг энергопотребления и экология данных</h1>
          <p>
            Управление инфраструктурой ЦОД, ресурсами хранения и жизненным
            циклом данных в единой системе.
          </p>
          <div className="login-features">
            <span>Инфраструктура ЦОД</span>
            <span>Ecology Index</span>
            <span>Управление хранением</span>
          </div>
        </div>
        <small>DCP Energy Monitoring System</small>
      </div>
      <div className="login-panel">
        <form className="login-form" onSubmit={submit}>
          <div>
            <h2>{register ? "Регистрация" : "Вход в систему"}</h2>
            <p>
              {register
                ? "Создайте учётную запись пользователя."
                : "Введите данные вашей учётной записи."}
            </p>
          </div>
          {success && (
            <Notice kind="success">
              Учётная запись создана. Войдите в систему.
            </Notice>
          )}
          {error !== null && <ErrorNotice error={error} />}
          <Field label="Логин">
            <input
              autoComplete="username"
              required
              maxLength={64}
              pattern={register ? "[A-Za-z0-9._\\-]+" : undefined}
              value={username}
              onChange={(e) => setUsername(e.target.value)}
            />
          </Field>
          {register && (
            <>
              <Field label="Email">
                <input
                  required
                  type="email"
                  maxLength={254}
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                />
              </Field>
              <Field label="Имя">
                <input
                  required
                  maxLength={100}
                  value={firstName}
                  onChange={(e) => setFirstName(e.target.value)}
                />
              </Field>
              <Field label="Фамилия">
                <input
                  required
                  maxLength={100}
                  value={lastName}
                  onChange={(e) => setLastName(e.target.value)}
                />
              </Field>
            </>
          )}
          <Field label="Пароль">
            <input
              type="password"
              required
              minLength={register ? 12 : 1}
              maxLength={128}
              autoComplete={register ? "new-password" : "current-password"}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
          </Field>
          <Button type="submit" disabled={pending}>
            {pending ? "Подождите…" : register ? "Создать аккаунт" : "Войти"}
          </Button>
          <Button
            variant="ghost"
            disabled={pending}
            onClick={() => {
              setRegister(!register);
              setError(null);
              setSuccess(false);
              setPassword("");
            }}
          >
            {register ? "Уже есть учётная запись? Войти" : "Зарегистрироваться"}
          </Button>
        </form>
      </div>
    </div>
  );
}
