import { useRef, useState, type FormEvent } from 'react';
import { useAuth } from '../auth/AuthContext';
import { Alert, ErrorMessage, LoadError } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { PasswordField, TextField } from '../components/Field';
import { ProgressAnnouncer, useInvalidFocus } from '../components/Form';
import { AuthLayout } from '../components/Shell';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { api, isApiError } from '../lib/api';
import { webDeviceInfo } from '../lib/browser';
import { createPasswordSetup } from '../lib/crypto';
import { fieldErrors } from '../lib/errors';
import { useDocumentTitle, useResource } from '../lib/hooks';
import { navigate } from '../lib/router';
import { checkDisplayName, checkNewPassword, checkUsername, compact, type Errors } from '../lib/validation';
import { S } from '../strings';
import './pages.css';

type Step = 'derive' | 'create' | 'login';

const STEP_LABEL: Record<Step, string> = {
  derive: S.auth.securingPassword,
  create: S.setup.creating,
  login: S.auth.signingIn,
};

const FIELD_PATHS = { bootstrapToken: 'token', 'password.*': 'password' };

export function SetupPage() {
  useDocumentTitle(S.app.documentTitle(S.setup.title));
  const status = useResource(() => api.setupStatus(), []);
  const [complete, setComplete] = useState(false);

  let content;
  if (status.loading && !status.data) content = <Loading label={S.setup.checking} />;
  else if (status.error && !status.data) content = <LoadError error={status.error} onRetry={status.reload} />;
  else if (complete || status.data?.setupRequired !== true) content = <SetupComplete />;
  else content = <SetupForm onComplete={() => setComplete(true)} />;

  return <AuthLayout>{content}</AuthLayout>;
}

function SetupComplete() {
  return (
    <div className="auth-success">
      <h1>{S.setup.complete}</h1>
      <p>{S.setup.completeBody}</p>
      <ButtonLink to="/sign-in" variant="primary" block>
        {S.setup.goToSignIn}
      </ButtonLink>
    </div>
  );
}

function SetupForm({ onComplete }: { onComplete: () => void }) {
  const auth = useAuth();
  const toast = useToast();
  const [token, setToken] = useState('');
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [step, setStep] = useState<Step | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (step) return;
    const name = username.trim().toLowerCase();
    const shownName = displayName.trim();
    const found = compact({
      token: token.trim() ? null : S.validation.required,
      username: checkUsername(name),
      displayName: checkDisplayName(shownName),
      ...checkNewPassword(password, confirm),
    });
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }
    let created = false;
    try {
      setStep('derive');
      const passwordSetup = await createPasswordSetup(password);
      setStep('create');
      await api.setup({ bootstrapToken: token.trim(), username: name, displayName: shownName, password: passwordSetup });
      created = true;
      setStep('login');
      // The key just derived is the account's key, so signing in needs no second derivation.
      const { session } = await api.login({ username: name, authKey: passwordSetup.authKey, device: webDeviceInfo() });
      auth.signedIn(session);
      toast.success(S.setup.welcome(session.user.displayName));
      navigate('/', { replace: true });
    } catch (e) {
      setStep(null);
      if (created) {
        toast.info(S.setup.createdSignIn);
        navigate('/sign-in', { replace: true });
        return;
      }
      if (isApiError(e, 'setup_complete')) {
        onComplete();
        return;
      }
      if (isApiError(e, 'invalid_credentials')) {
        setErrors({ token: S.setup.wrongToken });
        focusInvalid();
        return;
      }
      const mapped = fieldErrors(e, FIELD_PATHS);
      if (Object.keys(mapped).length > 0) {
        setErrors(mapped);
        focusInvalid();
      }
      setError({ value: e, id: Date.now() });
    }
  };

  const busy = step !== null;
  return (
    <>
      <div className="auth-heading">
        <h1>{S.setup.heading}</h1>
        <p>{S.setup.lead}</p>
      </div>
      <form ref={formRef} className="form" onSubmit={submit} noValidate>
        {error ? <ErrorMessage key={error.id} error={error.value} overrides={{ setup_disabled: S.setup.disabled }} /> : null}
        <PasswordField
          label={S.setup.token}
          hint={S.setup.tokenHint}
          value={token}
          onChange={setToken}
          error={errors.token}
          autoComplete="off"
          readOnly={busy}
        />
        <TextField
          label={S.setup.username}
          hint={S.setup.usernameHint}
          value={username}
          onChange={setUsername}
          error={errors.username}
          autoComplete="username"
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
          readOnly={busy}
        />
        <TextField
          label={S.setup.displayName}
          hint={S.setup.displayNameHint}
          value={displayName}
          onChange={setDisplayName}
          error={errors.displayName}
          autoComplete="name"
          readOnly={busy}
        />
        <PasswordField
          label={S.setup.password}
          hint={S.setup.passwordHint}
          value={password}
          onChange={setPassword}
          error={errors.password}
          autoComplete="new-password"
          readOnly={busy}
        />
        <PasswordField
          label={S.setup.confirm}
          value={confirm}
          onChange={setConfirm}
          error={errors.confirm}
          autoComplete="new-password"
          readOnly={busy}
        />
        <Button type="submit" variant="primary" block loading={busy} loadingLabel={step ? STEP_LABEL[step] : undefined}>
          {S.setup.submit}
        </Button>
        <ProgressAnnouncer text={step ? STEP_LABEL[step] : null} />
        <Alert tone="info">{S.auth.passwordPrivacy}</Alert>
      </form>
    </>
  );
}
