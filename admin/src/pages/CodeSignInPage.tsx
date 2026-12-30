import { useRef, useState, type FormEvent } from 'react';
import { useAuth } from '../auth/AuthContext';
import { Alert, ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import { TextField } from '../components/Field';
import { useInvalidFocus } from '../components/Form';
import { AuthLayout } from '../components/Shell';
import { api } from '../lib/api';
import { webDeviceInfo } from '../lib/browser';
import { formatCode, isValidCode } from '../lib/codes';
import { useDocumentTitle } from '../lib/hooks';
import { Link, navigate } from '../lib/router';
import { S } from '../strings';
import './pages.css';

const ERRORS = {
  invalid_credentials: S.codeSignIn.invalid,
  account_disabled: S.auth.accountDisabled,
};

/** Public: opens an account with a one-time code made in the panel or in the app. */
export function CodeSignInPage() {
  const auth = useAuth();
  useDocumentTitle(S.app.documentTitle(S.codeSignIn.title));
  const [code, setCode] = useState('');
  const [invalid, setInvalid] = useState<string | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    const problem = !code.trim() ? S.validation.required : isValidCode(code) ? null : S.validation.code;
    setInvalid(problem);
    setError(null);
    if (problem) {
      focusInvalid();
      return;
    }
    setBusy(true);
    try {
      const { session } = await api.codeLogin({ code: formatCode(code), device: webDeviceInfo() });
      auth.signedIn(session);
      navigate('/', { replace: true });
    } catch (e) {
      setError({ value: e, id: Date.now() });
      setBusy(false);
    }
  };

  return (
    <AuthLayout>
      <div className="auth-heading">
        <h1>{S.codeSignIn.title}</h1>
        <p>{S.codeSignIn.lead}</p>
      </div>
      <form ref={formRef} className="form" onSubmit={submit} noValidate>
        {auth.state.status === 'signed-in' && !busy ? (
          <Alert tone="warning">{S.codeSignIn.replaces(auth.state.session.user.username)}</Alert>
        ) : null}
        {error ? <ErrorMessage key={error.id} error={error.value} overrides={ERRORS} /> : null}
        <TextField
          label={S.users.signinTitle}
          hint={S.codeSignIn.hint}
          value={code}
          onChange={setCode}
          onBlur={() => setCode((c) => (isValidCode(c) ? formatCode(c) : c))}
          error={invalid ?? undefined}
          mono
          autoComplete="one-time-code"
          autoCapitalize="characters"
          autoCorrect="off"
          spellCheck={false}
          readOnly={busy}
        />
        <Button type="submit" variant="primary" block loading={busy} loadingLabel={S.auth.signingIn}>
          {S.auth.signIn}
        </Button>
      </form>
      <p className="auth-links">
        {S.codeSignIn.havePassword} <Link to="/sign-in">{S.codeSignIn.withPassword}</Link>
      </p>
    </AuthLayout>
  );
}
