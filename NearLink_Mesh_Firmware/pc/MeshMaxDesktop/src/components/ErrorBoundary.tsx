import { Component, type ErrorInfo, type ReactNode } from 'react'

type Props = {
  children: ReactNode
}

type State = {
  error: Error | null
}

export default class ErrorBoundary extends Component<Props, State> {
  state: State = { error: null }

  static getDerivedStateFromError(error: Error): State {
    return { error }
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('[Mesh MAX] render error:', error, info.componentStack)
  }

  render() {
    if (this.state.error) {
      return (
        <div
          style={{
            minHeight: '100vh',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            justifyContent: 'center',
            gap: 12,
            padding: 32,
            background: '#fef2f2',
            color: '#991b1b',
            fontFamily: 'Segoe UI, sans-serif',
          }}
        >
          <h2 style={{ fontSize: 18, fontWeight: 700, margin: 0 }}>界面渲染出错</h2>
          <p style={{ maxWidth: 560, fontSize: 14, margin: 0, lineHeight: 1.5 }}>{this.state.error.message}</p>
          <button
            type="button"
            style={{
              marginTop: 8,
              padding: '10px 18px',
              borderRadius: 10,
              border: 'none',
              background: '#2563eb',
              color: '#fff',
              cursor: 'pointer',
            }}
            onClick={() => this.setState({ error: null })}
          >
            重试
          </button>
        </div>
      )
    }
    return this.props.children
  }
}
