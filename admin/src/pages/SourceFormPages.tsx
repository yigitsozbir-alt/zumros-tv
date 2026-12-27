import { useCallback, useId, useRef, useState, type FormEvent } from 'react';
import { Alert, ErrorMessage, LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button, ButtonLink } from '../components/Button';
import { Card } from '../components/Card';
import { ConfirmDialog } from '../components/Dialog';
import { Fieldset, PasswordField, Switch, TextField } from '../components/Field';
import { CopyField } from '../components/CodeReveal';
import { FormActions, useInvalidFocus } from '../components/Form';
import { Icon } from '../components/Icon';
import { PageHeader } from '../components/PageHeader';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { EnabledBadge, HealthDetails, KindBadge, LastTestSummary, TestResultAlert, useSourceTests } from '../features/sources';
import { RecordedNote } from '../features/account';
import { describeError, fieldErrors } from '../lib/errors';
import { useResource } from '../lib/hooks';
import { navigate } from '../lib/router';
import { useSourceScope } from '../lib/source-scope';
import type { NewSource, Source, SourceKind, SourcePatch, SourceTest, StoredConfig } from '../lib/types';
import {
  checkCredential,
  checkPlaylistUrl,
  checkPosition,
  checkSourceName,
  checkXtreamServer,
  compact,
  trimServer,
  type Errors,
} from '../lib/validation';
import { S } from '../strings';
import './pages.css';
import './SourceFormPages.css';

/** Request paths of validation errors → this form's field names. */
const FIELD_PATHS = {
  name: 'name',
  position: 'position',
  'm3u.url': 'url',
  'm3u.*': 'url',
  m3u: 'url',
  'xtream.server': 'server',
  'xtream.username': 'xtreamUsername',
  'xtream.password': 'xtreamPassword',
};

const SECRET_INPUT = { autoComplete: 'off', autoCorrect: 'off', autoCapitalize: 'none', spellCheck: false } as const;

function KindPicker({ value, onChange }: { value: SourceKind; onChange: (kind: SourceKind) => void }) {
  const name = useId();
  const options: { kind: SourceKind; title: string; body: string }[] = [
    { kind: 'm3u', title: S.sourceForm.kindM3uTitle, body: S.sourceForm.kindM3uBody },
    { kind: 'xtream', title: S.sourceForm.kindXtreamTitle, body: S.sourceForm.kindXtreamBody },
  ];
  return (
    <Fieldset legend={S.sourceForm.kind}>
      <div className="kind-picker">
        {options.map((option) => (
          <label key={option.kind} className="kind-picker__option">
            <input
              type="radio"
              name={name}
              value={option.kind}
              checked={value === option.kind}
              onChange={() => onChange(option.kind)}
              className="kind-picker__input"
            />
            <span className="kind-picker__card">
              <span className="kind-picker__title">
                <Icon name={option.kind === 'm3u' ? 'sources' : 'server'} size={18} />
                {option.title}
              </span>
              <span className="kind-picker__body">{option.body}</span>
            </span>
          </label>
        ))}
      </div>
    </Fieldset>
  );
}

export function SourceCreatePage() {
  const { api, account, list, listTitle } = useSourceScope();
  const toast = useToast();
  const [kind, setKind] = useState<SourceKind>('m3u');
  const [name, setName] = useState('');
  const [url, setUrl] = useState('');
  const [server, setServer] = useState('');
  const [xtreamUsername, setXtreamUsername] = useState('');
  const [xtreamPassword, setXtreamPassword] = useState('');
  const [enabled, setEnabled] = useState(true);
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [saving, setSaving] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (saving) return;
    const trimmedName = name.trim();
    const found = compact(
      kind === 'm3u'
        ? { name: checkSourceName(trimmedName), url: checkPlaylistUrl(url.trim()) }
        : {
            name: checkSourceName(trimmedName),
            server: checkXtreamServer(trimServer(server)),
            xtreamUsername: checkCredential(xtreamUsername),
            xtreamPassword: checkCredential(xtreamPassword),
          },
    );
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }
    const body: NewSource = { name: trimmedName, kind };
    if (kind === 'm3u') body.m3u = { url: url.trim() };
    else body.xtream = { server: trimServer(server), username: xtreamUsername, password: xtreamPassword };
    body.enabled = enabled;

    setSaving(true);
    try {
      const { source } = await api.create(body);
      setUrl('');
      setXtreamPassword('');
      toast.success(S.sourceForm.added(source.name));
      navigate(list);
    } catch (e) {
      setSaving(false);
      const mapped = fieldErrors(e, FIELD_PATHS);
      setErrors(mapped);
      if (Object.keys(mapped).length > 0) focusInvalid();
      setError({ value: e, id: Date.now() });
    }
  };

  return (
    <>
      <PageHeader
        title={S.sourceForm.addTitle}
        description={account ? S.account.addLead(account.displayName) : S.sourceForm.addLead}
        back={{ to: list, label: listTitle }}
      />
      <form ref={formRef} className="source-form" onSubmit={submit} noValidate>
        {account ? <RecordedNote name={account.displayName} /> : null}
        <Alert tone="info" icon="shield">
          {S.sourceForm.authorizedNotice}
        </Alert>
        {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
        <Card>
          <KindPicker
            value={kind}
            onChange={(next) => {
              setKind(next);
              setErrors({});
            }}
          />
          <TextField
            label={S.sourceForm.name}
            hint={S.sourceForm.nameHint}
            value={name}
            onChange={setName}
            error={errors.name}
            maxLength={80}
            autoComplete="off"
          />
          {kind === 'm3u' ? (
            <TextField
              label={S.sourceForm.url}
              value={url}
              onChange={setUrl}
              error={errors.url}
              placeholder={S.sourceForm.urlPlaceholder}
              type="url"
              inputMode="url"
              mono
              {...SECRET_INPUT}
            />
          ) : (
            <>
              <TextField
                label={S.sourceForm.server}
                value={server}
                onChange={setServer}
                error={errors.server}
                placeholder={S.sourceForm.serverPlaceholder}
                type="url"
                inputMode="url"
                mono
                {...SECRET_INPUT}
              />
              <div className="form-grid">
                <TextField
                  label={S.sourceForm.username}
                  value={xtreamUsername}
                  onChange={setXtreamUsername}
                  error={errors.xtreamUsername}
                  {...SECRET_INPUT}
                />
                <PasswordField
                  label={S.sourceForm.password}
                  value={xtreamPassword}
                  onChange={setXtreamPassword}
                  error={errors.xtreamPassword}
                  autoComplete="off"
                />
              </div>
            </>
          )}
          <p className="auth-note">
            <Icon name="shield" size={16} />
            <span>{S.sourceForm.neverShownAgain}</span>
          </p>
        </Card>
        <Card>
          <Switch
            checked={enabled}
            onChange={setEnabled}
            label={S.sourceForm.enabled}
            description={S.sourceForm.enabledHint}
          />
        </Card>
        <FormActions>
          <ButtonLink to={list} variant="secondary">
            {S.common.cancel}
          </ButtonLink>
          <Button type="submit" variant="primary" icon="plus" loading={saving} loadingLabel={S.sourceForm.adding}>
            {S.sourceForm.submitAdd}
          </Button>
        </FormActions>
      </form>
    </>
  );
}

/** Shows a source's stored address and credentials to the administrator, for as long as wanted. */
function StoredDetails({ source }: { source: Source }) {
  const { api } = useSourceScope();
  const [stored, setStored] = useState<StoredConfig | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [busy, setBusy] = useState(false);

  const show = async () => {
    setBusy(true);
    setError(null);
    try {
      setStored(await api.reveal(source.id));
    } catch (e) {
      setError({ value: e, id: Date.now() });
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="stored-details">
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      {stored?.m3u ? <CopyField label={S.account.storedUrl} value={stored.m3u.url} /> : null}
      {stored?.xtream ? (
        <>
          <CopyField label={S.account.storedServer} value={stored.xtream.server} />
          <CopyField label={S.account.storedUsername} value={stored.xtream.username} />
          <CopyField label={S.account.storedPassword} value={stored.xtream.password} />
        </>
      ) : null}
      {stored ? (
        <Button icon="eyeOff" onClick={() => setStored(null)}>
          {S.common.hide}
        </Button>
      ) : (
        <Button icon="eye" onClick={show} loading={busy}>
          {S.account.reveal}
        </Button>
      )}
    </div>
  );
}

export function SourceEditPage({ id }: { id: string }) {
  const { api, list, listTitle } = useSourceScope();
  const source = useResource((signal) => api.get(id, signal).then((r) => r.source), [id]);
  const back = { to: list, label: listTitle };

  if (source.error && !source.data) {
    return (
      <>
        <PageHeader title={S.sources.title} back={back} />
        <LoadError error={source.error} onRetry={source.reload} />
      </>
    );
  }
  if (!source.data) {
    return (
      <>
        <PageHeader title={S.sources.title} back={back} />
        <Loading label={S.app.loading} />
      </>
    );
  }
  return <SourceEditor source={source.data} onChange={(next) => source.setData(() => next)} />;
}

function SourceEditor({ source, onChange }: { source: Source; onChange: (source: Source) => void }) {
  const { api, account, list, listTitle } = useSourceScope();
  const toast = useToast();
  const [name, setName] = useState(source.name);
  const [position, setPosition] = useState(String(source.position));
  const [enabled, setEnabled] = useState(source.enabled);
  const [url, setUrl] = useState('');
  const [server, setServer] = useState('');
  const [xtreamUsername, setXtreamUsername] = useState('');
  const [xtreamPassword, setXtreamPassword] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [saving, setSaving] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const onTested = useCallback(
    (_id: string, result: SourceTest) => onChange({ ...source, lastTest: result }),
    [onChange, source],
  );
  const tests = useSourceTests(onTested);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (saving) return;
    const trimmedName = name.trim();
    const found = compact({
      name: checkSourceName(trimmedName),
      position: checkPosition(position),
      url: source.kind === 'm3u' && url.trim() ? checkPlaylistUrl(url.trim()) : null,
      server: source.kind === 'xtream' && server.trim() ? checkXtreamServer(trimServer(server)) : null,
      xtreamUsername: source.kind === 'xtream' && xtreamUsername ? checkCredential(xtreamUsername) : null,
      xtreamPassword: source.kind === 'xtream' && xtreamPassword ? checkCredential(xtreamPassword) : null,
    });
    // Saved credentials belong to the saved server; the API asks for them with a new one.
    if (found.server === undefined && source.kind === 'xtream' && server.trim() && !(xtreamUsername && xtreamPassword)) {
      found.server = S.sourceForm.serverNeedsAccount;
    }
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }

    // Only what changed; credentials only when typed in, each Xtream field on its own.
    const patch: SourcePatch = {};
    if (trimmedName !== source.name) patch.name = trimmedName;
    if (enabled !== source.enabled) patch.enabled = enabled;
    const newPosition = Number(position.trim());
    if (newPosition !== source.position) patch.position = newPosition;
    if (source.kind === 'm3u' && url.trim()) patch.m3u = { url: url.trim() };
    if (source.kind === 'xtream') {
      const xtream: NonNullable<SourcePatch['xtream']> = {};
      if (server.trim()) xtream.server = trimServer(server);
      if (xtreamUsername) xtream.username = xtreamUsername;
      if (xtreamPassword) xtream.password = xtreamPassword;
      if (Object.keys(xtream).length > 0) patch.xtream = xtream;
    }
    if (Object.keys(patch).length === 0) {
      toast.info(S.sourceForm.nothingToSave);
      return;
    }

    setSaving(true);
    try {
      const { source: saved } = await api.update(source.id, patch);
      onChange(saved);
      setUrl('');
      setServer('');
      setXtreamUsername('');
      setXtreamPassword('');
      toast.success(S.sourceForm.saved(saved.name));
    } catch (e) {
      const mapped = fieldErrors(e, FIELD_PATHS);
      setErrors(mapped);
      if (Object.keys(mapped).length > 0) focusInvalid();
      setError({ value: e, id: Date.now() });
    } finally {
      setSaving(false);
    }
  };

  const refresh = async () => {
    setRefreshing(true);
    try {
      const { source: updated } = await api.refresh(source.id);
      onChange(updated);
      toast.success(S.sources.reloadRequested(updated.name));
    } catch (e) {
      toast.error(describeError(e));
    } finally {
      setRefreshing(false);
    }
  };

  const unchanged = S.sourceForm.unchanged;
  return (
    <>
      <PageHeader
        title={source.name}
        back={{ to: list, label: listTitle }}
        meta={
          <>
            <KindBadge kind={source.kind} />
            <EnabledBadge enabled={source.enabled} />
            <Badge>{S.sources.version(source.version)}</Badge>
          </>
        }
        description={S.sourceForm.editLead}
        actions={
          <>
            <Button icon="refresh" onClick={refresh} loading={refreshing} loadingLabel={S.sources.reloading}>
              {S.sources.reload}
            </Button>
            <Button variant="danger-ghost" icon="trash" onClick={() => setDeleting(true)}>
              {S.sources.delete}
            </Button>
          </>
        }
      />
      {account ? (
        <div className="page-note">
          <RecordedNote name={account.displayName} />
        </div>
      ) : null}
      <div className="two-column two-column--wide-left">
        <form ref={formRef} className="source-form" onSubmit={submit} noValidate>
          {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
          <Card title={S.sourceForm.detailsTitle}>
            <TextField
              label={S.sourceForm.name}
              hint={S.sourceForm.nameHint}
              value={name}
              onChange={setName}
              error={errors.name}
              maxLength={80}
              autoComplete="off"
            />
            <TextField
              label={S.sourceForm.position}
              hint={S.sourceForm.positionHint}
              value={position}
              onChange={setPosition}
              error={errors.position}
              inputMode="numeric"
              className="input--narrow"
            />
            <Switch checked={enabled} onChange={setEnabled} label={S.sourceForm.enabled} description={S.sourceForm.enabledHint} />
          </Card>
          <Card title={S.sourceForm.credentialsTitle} description={S.sourceForm.credentialsLead}>
            <p className="current-address">
              <span className="current-address__label">{S.sourceForm.current}</span>
              <span className="code-text">{source.display.host}</span>
              {source.display.username ? <span className="code-text">{source.display.username}</span> : null}
            </p>
            {account ? <StoredDetails source={source} /> : null}
            {source.kind === 'm3u' ? (
              <TextField
                label={S.sourceForm.url}
                value={url}
                onChange={setUrl}
                error={errors.url}
                placeholder={unchanged}
                type="url"
                inputMode="url"
                mono
                {...SECRET_INPUT}
              />
            ) : (
              <>
                <TextField
                  label={S.sourceForm.server}
                  value={server}
                  onChange={setServer}
                  error={errors.server}
                  placeholder={unchanged}
                  type="url"
                  inputMode="url"
                  mono
                  {...SECRET_INPUT}
                />
                <div className="form-grid">
                  <TextField
                    label={S.sourceForm.username}
                    value={xtreamUsername}
                    onChange={setXtreamUsername}
                    error={errors.xtreamUsername}
                    placeholder={unchanged}
                    {...SECRET_INPUT}
                  />
                  <PasswordField
                    label={S.sourceForm.password}
                    value={xtreamPassword}
                    onChange={setXtreamPassword}
                    error={errors.xtreamPassword}
                    placeholder={unchanged}
                    autoComplete="off"
                  />
                </div>
              </>
            )}
            {account ? null : (
              <p className="auth-note">
                <Icon name="shield" size={16} />
                <span>{S.sourceForm.neverShownAgain}</span>
              </p>
            )}
          </Card>
          <FormActions>
            <ButtonLink to={list} variant="secondary">
              {S.common.cancel}
            </ButtonLink>
            <Button type="submit" variant="primary" icon="check" loading={saving} loadingLabel={S.common.saving}>
              {S.common.save}
            </Button>
          </FormActions>
        </form>
        <div className="page-stack">
          <Card title={S.sources.testTitle} description={S.sources.testLead}>
            <div className="test-row">
              <LastTestSummary test={source.lastTest} />
              <Button
                icon="zap"
                onClick={() => tests.run(source.id)}
                loading={tests.running[source.id]}
                loadingLabel={S.sources.testing}
              >
                {S.sources.testConnectivity}
              </Button>
            </div>
            {tests.results[source.id] ? (
              <TestResultAlert state={tests.results[source.id]!} onDismiss={() => tests.dismiss(source.id)} />
            ) : (
              <p className="small muted">{S.sources.testCaveat}</p>
            )}
          </Card>
          <Card title={S.sources.healthTitle} description={S.sources.healthLead}>
            <HealthDetails source={source} />
          </Card>
        </div>
      </div>
      <ConfirmDialog
        open={deleting}
        title={S.sources.deleteTitle(source.name)}
        body={S.sources.deleteBody}
        confirmLabel={S.sources.deleteConfirm}
        onClose={() => setDeleting(false)}
        onConfirm={async () => {
          await api.remove(source.id);
          toast.success(S.sources.deleted(source.name));
          setDeleting(false);
          navigate(list);
        }}
      />
    </>
  );
}
