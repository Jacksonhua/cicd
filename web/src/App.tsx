import { Navigate, Route, Routes } from 'react-router-dom'
import { AppShell } from './components/layout/AppShell'
import { ComingSoonPage } from './pages/ComingSoonPage'
import { GlobalSettingsPage } from './pages/GlobalSettingsPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { ProjectConfigOutputsPage } from './pages/ProjectConfigOutputsPage'
import { ProjectLayout } from './pages/ProjectLayout'
import { ProjectSettingsPage } from './pages/ProjectSettingsPage'
import { ProjectVariablesPage } from './pages/ProjectVariablesPage'
import { ProjectsPage } from './pages/ProjectsPage'

export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/projects" replace />} />
        <Route path="/projects" element={<ProjectsPage />} />
        <Route path="/projects/:projectId" element={<ProjectLayout />}>
          <Route index element={<Navigate to="settings" replace />} />
          <Route path="settings" element={<ProjectSettingsPage />} />
          <Route path="variables" element={<ProjectVariablesPage />} />
          <Route path="config-outputs" element={<ProjectConfigOutputsPage />} />
          <Route path="builds" element={<ComingSoonPage title="构建" />} />
          <Route path="deploys" element={<ComingSoonPage title="部署" />} />
        </Route>
        <Route path="/settings" element={<GlobalSettingsPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  )
}
