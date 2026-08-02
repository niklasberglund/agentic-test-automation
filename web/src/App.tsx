import { Navigate, Route, Routes } from "react-router-dom";
import { TopBar } from "./components/TopBar";
import { AnalyticsPage } from "./routes/AnalyticsPage";
import { DashboardPage } from "./routes/DashboardPage";
import { LaunchesPage } from "./routes/LaunchesPage";
import { RunDetailPage } from "./routes/RunDetailPage";
import { SettingsPage } from "./routes/SettingsPage";
import { TestCaseDetailPage } from "./routes/TestCaseDetailPage";
import { TestCasesPage } from "./routes/TestCasesPage";
import { ToolsPage } from "./routes/ToolsPage";
import { ViewDetailPage } from "./routes/ViewDetailPage";
import { ViewsPage } from "./routes/ViewsPage";

export function App() {
  return (
    <div className="shell">
      <TopBar />
      <Routes>
        <Route path="/" element={<Navigate to="/dashboard" replace />} />
        <Route path="/dashboard" element={<DashboardPage />} />

        <Route path="/launches" element={<LaunchesPage />} />
        <Route path="/runs/:runId" element={<RunDetailPage />} />

        <Route path="/tests" element={<TestCasesPage />} />
        <Route path="/tests/:testKey" element={<TestCaseDetailPage />} />

        <Route path="/analytics" element={<AnalyticsPage />} />

        <Route path="/repository" element={<ViewsPage />} />
        <Route path="/repository/views/:viewId" element={<ViewDetailPage />} />
        <Route path="/repository/tools" element={<ToolsPage />} />

        {/* Not one of the five: this configures the backend rather than reporting on it. */}
        <Route path="/settings" element={<SettingsPage />} />

        {/* The pre-B2 URLs. Views were linkable — a view detail page is the thing people
            paste to each other — so they redirect rather than 404. */}
        <Route path="/views" element={<Navigate to="/repository" replace />} />
        <Route path="/views/:viewId" element={<LegacyViewRedirect />} />
        <Route path="/tools" element={<Navigate to="/repository/tools" replace />} />
        <Route path="/runs" element={<Navigate to="/launches" replace />} />

        <Route path="*" element={<Navigate to="/dashboard" replace />} />
      </Routes>
    </div>
  );
}

/** `/views/:id` → `/repository/views/:id`, keeping the query string (`?version=`). */
function LegacyViewRedirect() {
  const path = window.location.pathname.replace(/^\/views\//, "/repository/views/");
  return <Navigate to={`${path}${window.location.search}`} replace />;
}
