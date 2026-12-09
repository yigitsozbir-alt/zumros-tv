import './Spinner.css';

export function Spinner({ size = 18 }: { size?: number }) {
  return (
    <svg className="spinner" viewBox="0 0 24 24" width={size} height={size} aria-hidden="true" focusable="false">
      <circle className="spinner__track" cx="12" cy="12" r="9" fill="none" strokeWidth="2.5" />
      <path className="spinner__head" d="M21 12a9 9 0 0 0-9-9" fill="none" strokeWidth="2.5" strokeLinecap="round" />
    </svg>
  );
}

/** A loading placeholder for a page region, announced to screen readers. */
export function Loading({ label }: { label: string }) {
  return (
    <div className="loading" role="status">
      <Spinner size={24} />
      <span>{label}</span>
    </div>
  );
}
