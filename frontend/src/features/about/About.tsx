import { Card, PageHeader } from "../../shared/ui";
export function About() {
  return (
    <>
      <PageHeader
        title="О проекте и авторе"
        description="DCP Energy Monitoring System"
      />
      <div className="grid">
        <Card title="Проект">
          <p>
            Система мониторинга инфраструктуры центров обработки данных и оценки
            экологичности хранения. Объединяет данные телеметрии,
            инвентаризации, анализа качества и избыточности, рекомендации и
            управление сроками хранения.
          </p>
          <dl className="detail-list">
            <dt>Клиент</dt>
            <dd>React, TypeScript, Vite, MUI, Recharts</dd>
            <dt>Backend</dt>
            <dd>Java 21, Spring Boot, PostgreSQL, Kafka, Redis</dd>
            <dt>Наблюдаемость</dt>
            <dd>Prometheus и Grafana</dd>
          </dl>
        </Card>
        <Card title="Автор">
          <dl className="detail-list">
            <dt>Разработчик</dt>
            <dd>{import.meta.env.VITE_AUTHOR_NAME || "Dmitriy (phex-x)"}</dd>
            {import.meta.env.VITE_AUTHOR_GROUP && (
              <>
                <dt>Группа</dt>
                <dd>{import.meta.env.VITE_AUTHOR_GROUP}</dd>
              </>
            )}
            <dt>Репозиторий</dt>
            <dd>
              <a
                href="https://github.com/phex-x/dcp-moitoring-system"
                target="_blank"
                rel="noreferrer"
              >
                GitHub — исходный код проекта
              </a>
            </dd>
          </dl>
        </Card>
      </div>
    </>
  );
}
