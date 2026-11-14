import { Component, type ErrorInfo, type ReactNode } from 'react';

interface Props {
  children: ReactNode;
  section?: string;
}

interface State {
  error: Error | null;
}

/** Keeps a render failure inside one section from unmounting the whole app. */
export default class ErrorBoundary extends Component<Props, State> {
  state: State = { error: null };

  static getDerivedStateFromError(error: Error): State {
    return { error };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    // eslint-disable-next-line no-console
    console.error(`render failure in ${this.props.section ?? 'component'}`, error, info.componentStack);
  }

  render() {
    if (this.state.error) {
      return (
        <div className="panel" role="alert">
          <h2>Something failed rendering{this.props.section ? ` ${this.props.section}` : ''}</h2>
          <p className="error">{this.state.error.message}</p>
          <button className="ghost" onClick={() => this.setState({ error: null })}>
            Try again
          </button>
        </div>
      );
    }
    return this.props.children;
  }
}
