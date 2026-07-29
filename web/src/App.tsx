import { Navigate, Route, Routes } from "react-router-dom";
import { ViewsPage } from "./routes/ViewsPage";
import { ViewDetailPage } from "./routes/ViewDetailPage";
import { RunsPage } from "./routes/RunsPage";
import { RunDetailPage } from "./routes/RunDetailPage";
import { ToolsPage } from "./routes/ToolsPage";
import { Sidebar } from "./components/Sidebar";

export function App() {
  return (
    <div className="shell">
      <Sidebar />
      <div className="shell__main">
        <Routes>
          <Route path="/" element={<Navigate to="/views" replace />} />
          <Route path="/views" element={<ViewsPage />} />
          <Route path="/views/:viewId" element={<ViewDetailPage />} />
          <Route path="/runs" element={<RunsPage />} />
          <Route path="/runs/:runId" element={<RunDetailPage />} />
          <Route path="/tools" element={<ToolsPage />} />
          <Route path="*" element={<Navigate to="/views" replace />} />
        </Routes>
      </div>
    </div>
  );
}
