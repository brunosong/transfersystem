import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, Link, Navigate, RouterProvider, useParams } from 'react-router-dom'
import { Layout } from './components/Layout'
import { Button, Card, EmptyState } from './components/ui'
import './index.css'
import { CurriculumDetailPage } from './pages/authoring/CurriculumDetailPage'
import { CurriculumListPage } from './pages/authoring/CurriculumListPage'
import { SubjectDetailPage } from './pages/authoring/SubjectDetailPage'
import { ContentsPage } from './pages/ContentsPage'
import { DashboardPage } from './pages/DashboardPage'
import { DeploymentDetailPage } from './pages/DeploymentDetailPage'
import { DeploymentsPage } from './pages/DeploymentsPage'
import { NewDeploymentPage } from './pages/NewDeploymentPage'
import { SourcesPage } from './pages/SourcesPage'
import { TargetCurriculumPage } from './pages/TargetCurriculumPage'
import { TargetDbPage } from './pages/TargetDbPage'
import { TargetsPage } from './pages/TargetsPage'

const queryClient = new QueryClient({
  defaultOptions: {
    queries: { refetchOnWindowFocus: true, staleTime: 1000 },
  },
})

/** 예전 주소(/transfers/...)로 들어와도 새 화면으로 보낸다 */
function LegacyDeploymentRedirect() {
  const { deploymentId } = useParams()
  return <Navigate to={deploymentId ? `/deployments/${deploymentId}` : '/deployments'} replace />
}

const router = createBrowserRouter([
  {
    element: <Layout />,
    children: [
      { index: true, element: <DashboardPage /> },
      { path: 'contents', element: <ContentsPage /> },
      { path: 'authoring', element: <CurriculumListPage /> },
      { path: 'authoring/:curriculumId', element: <CurriculumDetailPage /> },
      { path: 'authoring/:curriculumId/subjects/:subjectId', element: <SubjectDetailPage /> },
      { path: 'deployments', element: <DeploymentsPage /> },
      { path: 'deployments/new', element: <NewDeploymentPage /> },
      { path: 'deployments/:deploymentId', element: <DeploymentDetailPage /> },
      { path: 'targets/:targetId/curriculums/:curriculumId', element: <TargetCurriculumPage /> },
      { path: 'target-db', element: <TargetDbPage /> },
      { path: 'settings', element: <Navigate to="/settings/sources" replace /> },
      { path: 'settings/sources', element: <SourcesPage /> },
      { path: 'settings/targets', element: <TargetsPage /> },
      { path: 'transfers/new', element: <Navigate to="/deployments/new" replace /> },
      { path: 'transfers/:deploymentId?', element: <LegacyDeploymentRedirect /> },
      {
        path: '*',
        element: (
          <Card>
            <EmptyState
              title="페이지를 찾을 수 없습니다"
              action={
                <Link to="/">
                  <Button variant="secondary">대시보드로</Button>
                </Link>
              }
            />
          </Card>
        ),
      },
    ],
  },
])

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
)
