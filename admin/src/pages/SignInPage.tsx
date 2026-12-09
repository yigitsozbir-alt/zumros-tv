import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useAuth } from '../auth/AuthContext';
import { Alert, ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import { PasswordField, TextField } from '../components/Field';
import { ProgressAnnouncer, useInvalidFocus } from '../components/Form';
import { Icon } from '../components/Icon';
import { AuthLayout } from '../components/Shell';
import { api, isApiError } from '../lib/api';
import { webDeviceInfo } from '../lib/browser';
import { deriveForLogin } from '../lib/crypto';
import { useDocumentTitle } from '../lib/hooks';
import { Link, navigate } from '../lib/router';
import { compact, type Errors } from '../lib/validation';
import { S } from '../strings';
import './pages.css';

type Step = 'prelogin' | 'derive' | 'login';

const STEP_LABEL: Record<Step, string> = {
  prelogin: S.auth.checkingAccount,
  derive: S.auth.securingPassword,
  login: S.auth.signingIn,
};

const ERRORS = {
  invalid_credentials: S.auth.invalidCredentials,
  admin_only: S.auth.adminOnly,
  account_disabled: S.auth.accountDisabled,
};

export function SignInPage() {
  useDocumentTitle(S.app.documentTitle(S.auth.signInTitle));
  const auth = useAuth();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [step, setStep] = useState<Step | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  const passwordRef = useRef<HTMLInputElement>(null);
  const focusInvalid = useInvalidFocus(formRef);
  const signedIn = auth.state.status === 'signed-in';

  useEffect(() => {
    if (signedIn && step === null) navigate('/', { replace: true });
  }, [signedIn, step]);

  useEffect(() => {
    const controller = new AbortController();
    api.setupStatus().then(
      (status) => {
        if (!controller.signal.aborted && status.setupRequired === true) navigate('/setup', { replace: true });
      },
      () => {
        // The sign-in form works without this answer.
      },
    );
    return () => controller.abort();
  }, []);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (step) return;
    const name = username.trim().toLowerCase();
    const found = compact({
      username: name ? null : S.validation.required,
      password: password ? null : S.validation.required,
    });
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }
    try {
      setStep('prelogin');
      const { kdf } = await api.prelogin(name);
      setStep('derive');
      const authKey = await deriveForLogin(password, kdf);
      setStep('login');
      const { session } = await api.login({ username: name, authKey, device: webDeviceInfo() });
      setPassword('');
      auth.signedIn(session);
      navigate(auth.takeReturnTo(), { replace: true });
    } catch (e) {
      setError({ value: e, id: Date.now() });
      setStep(null);
      if (isApiError(e, 'invalid_credentials')) {
        setPassword('');
        passwordRef.current?.focus();
      }
    }
  };

  return (
    <AuthLayout>
      <div className="auth-heading">
        <h1>{S.auth.signInHeading}</h1>
        <p>{S.auth.signInLead}</p>
      </div>
      <form ref={formRef} className="form" onSubmit={submit} noValidate>
        {auth.notice === 'expired' ? <Alert tone="info">{S.errors.sessionExpired}</Alert> : null}
        {auth.notice === 'signed-out' && !error ? <Alert tone="success">{S.auth.signedOut}</Alert> : null}
        {error ? <ErrorMessage key={error.id} error={error.value} overrides={ERRORS} /> : null}
        <TextField
          label={S.auth.username}
          value={username}
          onChange={setUsername}
          error={errors.username}
          autoComplete="username"
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
          name="username"
          readOnly={step !== null}
        />
        <PasswordField
          ref={passwordRef}
          label={S.auth.password}
          value={password}
          onChange={setPassword}
          error={errors.password}
          autoComplete="current-password"
          name="password"
          readOnly={step !== null}
        />
        <Button type="submit" variant="primary" block loading={step !== null} loadingLabel={step ? STEP_LABEL[step] : undefined}>
          {S.auth.signIn}
        </Button>
        <ProgressAnnouncer text={step ? STEP_LABEL[step] : null} />
        <p className="auth-note">
          <Icon name="shield" size={16} />
          <span>{S.auth.passwordPrivacy}</span>
        </p>
      </form>
      <p className="auth-links">
        {S.auth.haveInvite} <Link to="/invite">{S.auth.setPassword}</Link>
      </p>
    </AuthLayout>
  );
}
