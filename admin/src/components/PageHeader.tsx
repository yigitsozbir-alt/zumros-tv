import type { ReactNode } from 'react';
import { useArea } from '../lib/area';
import { useDocumentTitle } from '../lib/hooks';
import { Link } from '../lib/router';
import { S } from '../strings';
import { Icon } from './Icon';
import './PageHeader.css';

export interface PageHeaderProps {
  title: string;
  description?: ReactNode;
  actions?: ReactNode;
  back?: { to: string; label: string };
  meta?: ReactNode;
}

/** The page's h1; the shell moves focus to it after navigation. */
export function PageHeader({ title, description, actions, back, meta }: PageHeaderProps) {
  useDocumentTitle(useArea() === 'watch' ? S.watch.documentTitle(title) : S.app.documentTitle(title));
  return (
    <header className="page-header">
      {back ? (
        <Link to={back.to} className="page-header__back">
          <Icon name="chevronLeft" size={16} />
          {S.common.backTo(back.label)}
        </Link>
      ) : null}
      <div className="page-header__row">
        <div className="page-header__text">
          <h1 className="page-header__title" id="page-title" tabIndex={-1}>
            {title}
          </h1>
          {meta ? <div className="page-header__meta">{meta}</div> : null}
          {description ? <p className="page-header__description">{description}</p> : null}
        </div>
        {actions ? <div className="page-header__actions">{actions}</div> : null}
      </div>
    </header>
  );
}
