import { Navigate, Route, Routes } from 'react-router-dom'
import { AppShell } from './components/layout/AppShell'
import { BuildDetailPage } from './pages/BuildDetailPage'
import { GlobalSettingsPage } from './pages/GlobalSettingsPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { ProjectBuildsPage } from './pages/ProjectBuildsPage'
import { ProjectConfigOutputsPage } from './pages/ProjectConfigOutputsPage'
import { ProjectDeploysPage } from './pages/ProjectDeploysPage'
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
          <Route path="builds" element={<ProjectBuildsPage />} />
          <Route path="deploys" element={<ProjectDeploysPage />} />
        </Route>
        <Route path="/projects/:projectId/builds/:buildId" element={<BuildDetailPage />} />
        <Route path="/settings" element={<GlobalSettingsPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  )
}
