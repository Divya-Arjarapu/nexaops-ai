import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.tsx'
import { MsalProvider } from '@azure/msal-react'
import { entraConfigured, msalInstance } from './auth/entra.ts'
import { AuthenticatedWorkspace } from './auth/AuthenticatedWorkspace.tsx'

createRoot(document.getElementById('root')!).render(<StrictMode>
  {entraConfigured
    ? <MsalProvider instance={msalInstance}><AuthenticatedWorkspace /></MsalProvider>
    : <App />}
</StrictMode>)
