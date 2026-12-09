import type { ReactNode } from 'react';
import './Card.css';
import { Icon, type IconName } from './Icon';

export interface CardProps {
  title?: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  children?: ReactNode;
  /** Heading level of the title; cards are h2 under the page's h1. */
  as?: 'section' | 'div' | 'article';
  className?: string;
  flush?: boolean;
  titleId?: string;
}

export function Card({ title, description, actions, children, as = 'section', className, flush, titleId }: CardProps) {
  const Tag = as;
  return (
    <Tag
      className={['card', flush && 'card--flush', className].filter(Boolean).join(' ')}
      aria-labelledby={title && titleId ? titleId : undefined}
    >
      {title || actions ? (
        <header className="card__header">
          <div className="card__heading">
            {title ? (
              <h2 className="card__title" id={titleId}>
                {title}
              </h2>
            ) : null}
            {description ? <p className="card__description">{description}</p> : null}
          </div>
          {actions ? <div className="card__actions">{actions}</div> : null}
        </header>
      ) : null}
      {children}
    </Tag>
  );
}

export function EmptyState({
  icon = 'inbox',
  title,
  children,
  action,
}: {
  icon?: IconName;
  title: ReactNode;
  children?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="empty">
      <span className="empty__icon">
        <Icon name={icon} size={24} />
      </span>
      <p className="empty__title">{title}</p>
      {children ? <p className="empty__body">{children}</p> : null}
      {action ? <div className="empty__action">{action}</div> : null}
    </div>
  );
}

/** Label–value pairs: a `<dl>` laid out in a responsive grid. */
export function Details({ items, columns = 2 }: { items: { label: ReactNode; value: ReactNode }[]; columns?: 1 | 2 | 3 | 4 }) {
  return (
    <dl className={`details details--${columns}`}>
      {items.map((item, index) => (
        <div className="details__item" key={index}>
          <dt className="details__label">{item.label}</dt>
          <dd className="details__value">{item.value}</dd>
        </div>
      ))}
    </dl>
  );
}
