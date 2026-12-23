import { Component, type ErrorInfo, type ReactNode } from 'react'

export class ErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  componentDidCatch(error: Error, info: ErrorInfo) { console.error('Interface error', error, info) }
  render() {
    if (this.state.failed) return <main className="fatal-error" role="alert">
      <h1>Something went wrong</h1><p>Reload the workspace to try again.</p>
      <button onClick={() => window.location.reload()}>Reload workspace</button>
    </main>
    return this.props.children
  }
}
