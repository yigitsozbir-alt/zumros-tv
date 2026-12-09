import { useId, useState, type ComponentPropsWithRef, type InputHTMLAttributes, type ReactNode, type SelectHTMLAttributes } from 'react';
import { S } from '../strings';
import './Field.css';
import { Icon } from './Icon';

interface FieldFrameProps {
  id: string;
  label: ReactNode;
  hint?: ReactNode;
  error?: string | null;
  optional?: boolean;
  children: ReactNode;
}

function FieldFrame({ id, label, hint, error, optional, children }: FieldFrameProps) {
  return (
    <div className={`field${error ? ' field--invalid' : ''}`}>
      <label className="field__label" htmlFor={id}>
        {label}
        {optional ? <span className="field__optional"> ({S.common.optional})</span> : null}
      </label>
      {children}
      {hint ? (
        <p className="field__hint" id={`${id}-hint`}>
          {hint}
        </p>
      ) : null}
      {error ? (
        <p className="field__error" id={`${id}-error`}>
          <Icon name="alertCircle" size={16} />
          <span>{error}</span>
        </p>
      ) : null}
    </div>
  );
}

function describedBy(id: string, hint: unknown, error: unknown): string | undefined {
  const ids = [hint ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean);
  return ids.length ? ids.join(' ') : undefined;
}

export interface TextFieldProps extends Omit<ComponentPropsWithRef<'input'>, 'onChange' | 'value'> {
  label: ReactNode;
  value: string;
  onChange: (value: string) => void;
  hint?: ReactNode;
  error?: string | null;
  optional?: boolean;
  /** Monospaced, for codes and addresses. */
  mono?: boolean;
}

export function TextField({ label, value, onChange, hint, error, optional, mono, id, className, ...rest }: TextFieldProps) {
  const autoId = useId();
  const fieldId = id ?? autoId;
  return (
    <FieldFrame id={fieldId} label={label} hint={hint} error={error} optional={optional}>
      <input
        id={fieldId}
        className={['input', mono && 'input--mono', className].filter(Boolean).join(' ')}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(fieldId, hint, error)}
        {...rest}
      />
    </FieldFrame>
  );
}

export type PasswordFieldProps = Omit<TextFieldProps, 'type' | 'mono'>;

export function PasswordField({ label, value, onChange, hint, error, optional, id, ...rest }: PasswordFieldProps) {
  const autoId = useId();
  const fieldId = id ?? autoId;
  const [visible, setVisible] = useState(false);
  return (
    <FieldFrame id={fieldId} label={label} hint={hint} error={error} optional={optional}>
      <div className="input-group">
        <input
          id={fieldId}
          className="input input--with-action"
          type={visible ? 'text' : 'password'}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy(fieldId, hint, error)}
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
          {...rest}
        />
        <button
          type="button"
          className="input-group__action"
          aria-controls={fieldId}
          aria-pressed={visible}
          aria-label={visible ? S.common.hidePassword : S.common.showPassword}
          onClick={() => setVisible((v) => !v)}
          disabled={rest.disabled}
        >
          <Icon name={visible ? 'eyeOff' : 'eye'} size={18} />
        </button>
      </div>
    </FieldFrame>
  );
}

export interface SelectFieldProps extends Omit<SelectHTMLAttributes<HTMLSelectElement>, 'onChange' | 'value'> {
  label: ReactNode;
  value: string;
  onChange: (value: string) => void;
  options: { value: string; label: string }[];
  hint?: ReactNode;
  error?: string | null;
}

export function SelectField({ label, value, onChange, options, hint, error, id, ...rest }: SelectFieldProps) {
  const autoId = useId();
  const fieldId = id ?? autoId;
  return (
    <FieldFrame id={fieldId} label={label} hint={hint} error={error}>
      <div className="select">
        <select
          id={fieldId}
          className="input select__control"
          value={value}
          onChange={(e) => onChange(e.target.value)}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy(fieldId, hint, error)}
          {...rest}
        >
          {options.map((o) => (
            <option key={o.value} value={o.value}>
              {o.label}
            </option>
          ))}
        </select>
        <Icon name="chevronRight" size={16} className="select__chevron" />
      </div>
    </FieldFrame>
  );
}

export interface CheckboxProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange' | 'type'> {
  label: ReactNode;
  description?: ReactNode;
  checked: boolean;
  onChange: (checked: boolean) => void;
}

export function Checkbox({ label, description, checked, onChange, id, ...rest }: CheckboxProps) {
  const autoId = useId();
  const fieldId = id ?? autoId;
  return (
    <div className="checkbox">
      <input
        id={fieldId}
        type="checkbox"
        className="checkbox__input"
        checked={checked}
        onChange={(e) => onChange(e.target.checked)}
        aria-describedby={description ? `${fieldId}-description` : undefined}
        {...rest}
      />
      <label htmlFor={fieldId} className="checkbox__label">
        <span className="checkbox__text">{label}</span>
        {description ? (
          <span className="checkbox__description" id={`${fieldId}-description`}>
            {description}
          </span>
        ) : null}
      </label>
    </div>
  );
}

export interface SwitchProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  /** The accessible name; it may say more than the visible text, such as which item it switches. */
  label: string;
  /** Visible text, when it differs from `label`. */
  text?: string;
  hideLabel?: boolean;
  disabled?: boolean;
  busy?: boolean;
  description?: ReactNode;
}

export function Switch({ checked, onChange, label, text, hideLabel, disabled, busy, description }: SwitchProps) {
  const id = useId();
  const toggle = () => {
    if (!disabled && !busy) onChange(!checked);
  };
  return (
    <div className="switch-row">
      <button
        id={id}
        type="button"
        role="switch"
        className="switch"
        aria-label={label}
        aria-checked={checked}
        aria-busy={busy || undefined}
        aria-describedby={description ? `${id}-description` : undefined}
        disabled={disabled || busy}
        onClick={toggle}
      >
        <span className="switch__thumb" />
      </button>
      {hideLabel ? null : (
        <span className="switch-row__text">
          <span className="switch-row__label" aria-hidden="true" onClick={toggle}>
            {text ?? label}
          </span>
          {description ? (
            <span className="switch-row__description" id={`${id}-description`}>
              {description}
            </span>
          ) : null}
        </span>
      )}
    </div>
  );
}

export function Fieldset({
  legend,
  description,
  error,
  children,
}: {
  legend: ReactNode;
  description?: ReactNode;
  error?: string | null;
  children: ReactNode;
}) {
  return (
    <fieldset className={`fieldset${error ? ' fieldset--invalid' : ''}`}>
      <legend className="fieldset__legend">{legend}</legend>
      {description ? <p className="fieldset__description">{description}</p> : null}
      {children}
      {error ? (
        <p className="field__error" role="alert">
          <Icon name="alertCircle" size={16} />
          <span>{error}</span>
        </p>
      ) : null}
    </fieldset>
  );
}
