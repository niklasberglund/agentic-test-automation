import { Navigate, Route, Routes } from "react-router-dom";
import { ViewsPage } from "./routes/ViewsPage";
import { ViewDetailPage } from "./routes/ViewDetailPage";

export function App() {
  return (
    <Routes>
      <Route path="/" element={<Navigate to="/views" replace />} />
      <Route path="/views" element={<ViewsPage />} />
      <Route path="/views/:viewId" element={<ViewDetailPage />} />
      <Route path="*" element={<Navigate to="/views" replace />} />
    </Routes>
  );
}
