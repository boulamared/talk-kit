import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { App } from './App'
import { ProgrammePage } from './Programme'
import './styles.css'

createRoot(document.getElementById('root')!).render(<StrictMode>{window.location.hash.startsWith('#programme') ? <ProgrammePage /> : <App />}</StrictMode>)
