import type { ComponentPropsWithRef, ReactNode } from 'react';
import { Link, type LinkProps } from '../lib/router';
import './Button.css';
import { Icon, type IconName } from './Icon';
import { Spinner } from './Spinner';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger' | 'danger-ghost';
export type ButtonSize = 'md' | 'sm';

interface CommonProps {
  variant?: ButtonVariant;
  size?: ButtonSize;
  icon?: IconName;
  /** Full width on every screen. */
  block?: boolean;
  /** Hides the label visually; it stays the accessible name. */
  iconOnly?: boolean;
}

export interface ButtonProps extends ComponentPropsWithRef<'button'>, CommonProps {
  loading?: boolean;
  /** Shown instead of the label while loading. */
  loadingLabel?: ReactNode;
}

function classes({ variant = 'secondary', size = 'md', block, iconOnly }: CommonProps, extra?: string): string {
  return ['btn', `btn--${variant}`, `btn--${size}`, block && 'btn--block', iconOnly && 'btn--icon-only', extra]
    .filter(Boolean)
    .join(' ');
}

export function Button({
  variant,
  size,
  icon,
  block,
  iconOnly,
  loading = false,
  loadingLabel,
  disabled,
  className,
  children,
  type = 'button',
  ...rest
}: ButtonProps) {
  const iconSize = size === 'sm' ? 16 : 18;
  return (
    <button
      type={type}
      className={classes({ variant, size, block, iconOnly }, className)}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      {...rest}
    >
      {loading ? <Spinner size={iconSize} /> : icon ? <Icon name={icon} size={iconSize} /> : null}
      <span className={iconOnly ? 'visually-hidden' : 'btn__label'}>
        {loading && loadingLabel ? loadingLabel : children}
      </span>
    </button>
  );
}

export interface ButtonLinkProps extends LinkProps, CommonProps {
  /** An icon after the label, such as an arrow for "View all". */
  trailingIcon?: IconName;
}

export function ButtonLink({ variant, size, icon, trailingIcon, block, iconOnly, className, children, ...rest }: ButtonLinkProps) {
  const iconSize = size === 'sm' ? 16 : 18;
  return (
    <Link className={classes({ variant, size, block, iconOnly }, className)} {...rest}>
      {icon ? <Icon name={icon} size={iconSize} /> : null}
      <span className={iconOnly ? 'visually-hidden' : 'btn__label'}>{children}</span>
      {trailingIcon ? <Icon name={trailingIcon} size={iconSize} /> : null}
    </Link>
  );
}
