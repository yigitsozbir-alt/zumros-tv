import { useRef, useState, type FormEvent } from 'react';
import { Alert, ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { SelectField, TextField } from '../components/Field';
import { FormActions, useInvalidFocus } from '../components/Form';
import { api, isApiError } from '../lib/api';
import { formatCode, isValidCode } from '../lib/codes';
import type { AdminUser } from '../lib/types';
import { S } from '../strings';

/**
 * Signs a waiting TV in to an account: the admin types the code the TV shows. The TV holds a
 * secret of its own, so the code alone signs nothing in (docs/api.md, pairing).
 */
export function PairTvCard({ users, onPaired }: { users: AdminUser[]; onPaired: () => void }) {
  const choices = users.filter((u) => !u.disabled);
  const [code, setCode] = useState('');
  const [userId, setUserId] = useState(() => (choices.find((u) => u.role === 'user') ?? choices[0])?.id ?? '');
  const [codeError, setCodeError] = useState<string | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setError(null);
    setDone(null);
    if (!isValidCode(code)) {
      setCodeError(S.devices.pairCodeInvalid);
      focusInvalid();
      return;
    }
    setCodeError(null);
    setBusy(true);
    try {
      const result = await api.approvePairing({ code: formatCode(code), userId });
      setCode('');
      setDone(S.devices.pairDone(result.device.name, result.user.displayName));
      onPaired();
    } catch (e) {
      if (isApiError(e, 'pairing_not_found')) {
        setCodeError(S.devices.pairNotFound);
        focusInvalid();
      } else {
        setError({ value: e, id: Date.now() });
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card title={S.devices.pairTitle} description={S.devices.pairLead}>
      <form ref={formRef} className="form" onSubmit={submit} noValidate>
        {error ? <ErrorMessage key={error.id} error={error.value} overrides={{ account_disabled: S.devices.pairDisabled }} /> : null}
        {done ? <Alert tone="success">{done}</Alert> : null}
        <div className="form-grid">
          <TextField
            label={S.devices.pairCode}
            hint={S.devices.pairCodeHint}
            value={code}
            onChange={setCode}
            error={codeError}
            mono
            autoComplete="off"
            autoCapitalize="characters"
            spellCheck={false}
            readOnly={busy}
          />
          <SelectField
            label={S.devices.pairAccount}
            value={userId}
            onChange={setUserId}
            options={choices.map((u) => ({ value: u.id, label: `${u.displayName} (@${u.username})` }))}
            disabled={busy}
          />
        </div>
        <FormActions>
          <Button type="submit" variant="primary" icon="tv" loading={busy} loadingLabel={S.devices.pairSubmitting}>
            {S.devices.pairSubmit}
          </Button>
        </FormActions>
      </form>
    </Card>
  );
}
