import { useEffect, useRef, useState, type FormEvent } from 'react';
import { ErrorMessage } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { PasswordField, TextField } from '../components/Field';
import { ProgressAnnouncer, useInvalidFocus } from '../components/Form';
import { Icon } from '../components/Icon';
import { AuthLayout } from '../components/Shell';
import { api, isApiError } from '../lib/api';
import { formatCode, isValidCode } from '../lib/codes';
import { createPasswordSetup } from '../lib/crypto';
import { fieldErrors } from '../lib/errors';
import { useDocumentTitle } from '../lib/hooks';
import { Link, navigate } from '../lib/router';
import { checkNewPassword, compact, type Errors } from '../lib/validation';
import { S } from '../strings';
import './pages.css';

type Step = 'derive' | 'send';

const STEP_LABEL: Record<Step, string> = {
  derive: S.auth.securingPassword,
  send: S.common.saving,
};

function codeFromAddress(): string {
  const code = new URLSearchParams(window.location.search).get('code');
  return code ? formatCode(code) : '';
}

/** Public: sets a password from an invite or reset code. Signs nobody in. */
export function AcceptInvitePage() {
  useDocumentTitle(S.app.documentTitle(S.invite.title));
  const [code, setCode] = useState(codeFromAddress);
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [step, setStep] = useState<Step | null>(null);
  const [doneFor, setDoneFor] = useState<string | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  const successRef = useRef<HTMLHeadingElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  useEffect(() => {
    // The code is a credential: keep it out of the address bar, history and bookmarks.
    if (window.location.search) navigate('/invite', { replace: true });
  }, []);

  useEffect(() => {
    if (doneFor !== null) successRef.current?.focus();
  }, [doneFor]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (step) return;
    const found = compact({
      code: !code.trim() ? S.validation.required : isValidCode(code) ? null : S.validation.code,
      ...checkNewPassword(password, confirm),
    });
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }
    try {
      setStep('derive');
      const passwordSetup = await createPasswordSetup(password);
      setStep('send');
      const { username } = await api.acceptInvite({ code: formatCode(code), password: passwordSetup });
      setPassword('');
      setConfirm('');
      setDoneFor(username);
    } catch (e) {
      setStep(null);
      if (isApiError(e, 'invalid_credentials')) {
        setErrors({ code: S.invite.invalidCode });
        focusInvalid();
        return;
      }
      const mapped = fieldErrors(e, { 'password.*': 'password' });
      if (Object.keys(mapped).length > 0) {
        setErrors(mapped);
        focusInvalid();
      }
      setError({ value: e, id: Date.now() });
    }
  };

  if (doneFor !== null) {
    return (
      <AuthLayout>
        <div className="auth-success">
          <span className="auth-success__icon">
            <Icon name="check" size={24} />
          </span>
          <h1 tabIndex={-1} ref={successRef}>
            {S.invite.successTitle}
          </h1>
          <p>{S.invite.successBody(doneFor)}</p>
          <p className="small">{S.invite.successReset}</p>
          <ButtonLink to="/watch" variant="primary" block>
            {S.invite.openWatch}
          </ButtonLink>
        </div>
        <p className="auth-links">
          {S.invite.adminHint} <Link to="/sign-in">{S.invite.adminLink}</Link>
        </p>
      </AuthLayout>
    );
  }

  const busy = step !== null;
  return (
    <AuthLayout>
      <div className="auth-heading">
        <h1>{S.invite.heading}</h1>
        <p>{S.invite.lead}</p>
      </div>
      <form ref={formRef} className="form" onSubmit={submit} noValidate>
        {error ? (
          <ErrorMessage key={error.id} error={error.value} overrides={{ account_disabled: S.invite.disabled }} />
        ) : null}
        <TextField
          label={S.invite.code}
          hint={S.invite.codeHint}
          value={code}
          onChange={setCode}
          onBlur={() => setCode((c) => (isValidCode(c) ? formatCode(c) : c))}
          error={errors.code}
          mono
          autoComplete="one-time-code"
          autoCapitalize="characters"
          autoCorrect="off"
          spellCheck={false}
          readOnly={busy}
        />
        <PasswordField
          label={S.invite.password}
          hint={S.invite.passwordHint}
          value={password}
          onChange={setPassword}
          error={errors.password}
          autoComplete="new-password"
          readOnly={busy}
        />
        <PasswordField
          label={S.invite.confirm}
          value={confirm}
          onChange={setConfirm}
          error={errors.confirm}
          autoComplete="new-password"
          readOnly={busy}
        />
        <Button type="submit" variant="primary" block loading={busy} loadingLabel={step ? STEP_LABEL[step] : undefined}>
          {S.invite.submit}
        </Button>
        <ProgressAnnouncer text={step ? STEP_LABEL[step] : null} />
      </form>
      <p className="auth-links">
        {S.invite.adminHint} <Link to="/sign-in">{S.invite.adminLink}</Link>
      </p>
    </AuthLayout>
  );
}
