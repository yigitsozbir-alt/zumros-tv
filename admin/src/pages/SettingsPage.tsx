import { useRef, useState, type FormEvent } from 'react';
import { useAuth, useSession } from '../auth/AuthContext';
import { ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import { Card, Details } from '../components/Card';
import { PasswordField } from '../components/Field';
import { FormActions, ProgressAnnouncer, useInvalidFocus } from '../components/Form';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { useToast } from '../components/Toast';
import { SigninCodeDialog } from '../features/codes';
import { api, isApiError } from '../lib/api';
import { PANEL_VERSION } from '../lib/browser';
import { createPasswordSetup, deriveForLogin } from '../lib/crypto';
import { describeError, fieldErrors } from '../lib/errors';
import { formatDateTime, formatSkew } from '../lib/format';
import { useResource } from '../lib/hooks';
import { checkNewPassword, compact, type Errors } from '../lib/validation';
import { S } from '../strings';
import './pages.css';
import './SettingsPage.css';

type Step = 'prelogin' | 'derive' | 'send';

const STEP_LABEL: Record<Step, string> = {
  prelogin: S.auth.checkingAccount,
  derive: S.auth.securingPassword,
  send: S.settings.changing,
};

/** Clock differences under this are noise from the request's own travel time. */
const SKEW_TOLERANCE_MS = 2000;

function ChangePasswordForm() {
  const session = useSession();
  const toast = useToast();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [step, setStep] = useState<Step | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (step) return;
    const found = compact({
      current: current ? null : S.validation.required,
      ...(() => {
        const result = checkNewPassword(next, confirm);
        return { next: result.password, confirm: result.confirm };
      })(),
    });
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }
    try {
      setStep('prelogin');
      const { kdf } = await api.prelogin(session.user.username);
      setStep('derive');
      const currentAuthKey = await deriveForLogin(current, kdf);
      const password = await createPasswordSetup(next);
      setStep('send');
      await api.changePassword({ currentAuthKey, password });
      setCurrent('');
      setNext('');
      setConfirm('');
      toast.success(S.settings.passwordChanged);
    } catch (e) {
      if (isApiError(e, 'invalid_credentials')) {
        setErrors({ current: S.settings.wrongCurrent });
        focusInvalid();
      } else {
        const mapped = fieldErrors(e, { 'password.*': 'next', currentAuthKey: 'current' });
        setErrors(mapped);
        if (Object.keys(mapped).length > 0) focusInvalid();
        setError({ value: e, id: Date.now() });
      }
    } finally {
      setStep(null);
    }
  };

  const busy = step !== null;
  return (
    <form ref={formRef} className="form" onSubmit={submit} noValidate>
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      <input type="text" name="username" autoComplete="username" value={session.user.username} readOnly hidden />
      <PasswordField
        label={S.settings.currentPassword}
        value={current}
        onChange={setCurrent}
        error={errors.current}
        autoComplete="current-password"
        readOnly={busy}
      />
      <div className="form-grid">
        <PasswordField
          label={S.settings.newPassword}
          hint={S.settings.passwordHint}
          value={next}
          onChange={setNext}
          error={errors.next}
          autoComplete="new-password"
          readOnly={busy}
        />
        <PasswordField
          label={S.settings.confirmPassword}
          value={confirm}
          onChange={setConfirm}
          error={errors.confirm}
          autoComplete="new-password"
          readOnly={busy}
        />
      </div>
      <FormActions>
        <Button type="submit" variant="primary" icon="key" loading={busy} loadingLabel={step ? STEP_LABEL[step] : undefined}>
          {S.settings.changePassword}
        </Button>
      </FormActions>
      <ProgressAnnouncer text={step ? STEP_LABEL[step] : null} />
    </form>
  );
}

function About() {
  const health = useResource(async () => {
    const sent = Date.now();
    const answer = await api.health();
    const received = Date.now();
    return { ...answer, skew: answer.serverTime - (sent + received) / 2 };
  }, []);

  let clock: string;
  let serverTime: string;
  let apiVersion: string;
  if (health.data) {
    const skew = health.data.skew;
    clock =
      Math.abs(skew) < SKEW_TOLERANCE_MS
        ? S.settings.clockInSync
        : skew > 0
          ? S.settings.clockBehind(formatSkew(skew))
          : S.settings.clockAhead(formatSkew(skew));
    serverTime = formatDateTime(health.data.serverTime);
    apiVersion = `v${health.data.apiVersion}`;
  } else {
    const pending = health.error ? S.settings.serverUnreachable : S.settings.checkingServer;
    clock = pending;
    serverTime = pending;
    apiVersion = pending;
  }

  return (
    <Card
      title={S.settings.about}
      actions={
        health.error ? (
          <Button size="sm" icon="refresh" onClick={health.reload}>
            {S.common.retry}
          </Button>
        ) : null
      }
    >
      <Details
        columns={2}
        items={[
          { label: S.settings.panelVersion, value: <span className="code-text">{PANEL_VERSION}</span> },
          { label: S.settings.apiVersion, value: apiVersion },
          { label: S.settings.serverTime, value: serverTime },
          { label: S.settings.clock, value: clock },
        ]}
      />
      {health.error ? <p className="small muted">{describeError(health.error)}</p> : null}
    </Card>
  );
}

export function SettingsPage() {
  const session = useSession();
  const auth = useAuth();
  const [codeOpen, setCodeOpen] = useState(false);
  const [signingOut, setSigningOut] = useState(false);
  const { user, device } = session;

  return (
    <>
      <PageHeader title={S.settings.title} description={S.settings.lead} />
      <div className="settings">
        <Card title={S.settings.account}>
          <Details
            columns={3}
            items={[
              { label: S.settings.displayName, value: user.displayName },
              { label: S.settings.username, value: `@${user.username}` },
              { label: S.settings.role, value: user.role === 'admin' ? S.users.roleAdmin : S.users.roleUser },
            ]}
          />
        </Card>
        <Card title={S.settings.changePassword} description={S.settings.changePasswordLead}>
          <ChangePasswordForm />
        </Card>
        <div className="two-column">
          <Card title={S.settings.signInTv} description={S.settings.signInTvLead}>
            <div>
              <Button variant="secondary" icon="tv" onClick={() => setCodeOpen(true)}>
                {S.settings.createCode}
              </Button>
            </div>
          </Card>
          <Card title={S.settings.session} description={S.settings.sessionLead}>
            <Details
              items={[
                { label: S.settings.device, value: device.name },
                { label: S.settings.signedInSince, value: <RelativeTime at={device.createdAt} /> },
              ]}
            />
            <div>
              <Button
                variant="secondary"
                icon="logout"
                loading={signingOut}
                loadingLabel={S.nav.signingOut}
                onClick={async () => {
                  setSigningOut(true);
                  await auth.signOut();
                }}
              >
                {S.settings.signOut}
              </Button>
            </div>
          </Card>
        </div>
        <About />
      </div>
      {codeOpen ? (
        <SigninCodeDialog target={{ kind: 'self', displayName: user.displayName }} onClose={() => setCodeOpen(false)} />
      ) : null}
    </>
  );
}
