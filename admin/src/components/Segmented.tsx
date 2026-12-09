import { useId } from 'react';

export interface SegmentedOption<T extends string> {
  value: T;
  label: string;
  count?: number;
}

/** A small radio group that looks like a segmented control. */
export function Segmented<T extends string>({
  label,
  value,
  onChange,
  options,
}: {
  label: string;
  value: T;
  onChange: (value: T) => void;
  options: SegmentedOption<T>[];
}) {
  const name = useId();
  return (
    <div className="segmented" role="radiogroup" aria-label={label}>
      {options.map((option) => {
        const id = `${name}-${option.value}`;
        return (
          <span key={option.value} className="segmented__option">
            <input
              id={id}
              type="radio"
              name={name}
              className="segmented__input"
              value={option.value}
              checked={value === option.value}
              onChange={() => onChange(option.value)}
            />
            <label htmlFor={id} className="segmented__label">
              {option.label}
              {option.count === undefined ? null : <span className="segmented__count">{option.count}</span>}
            </label>
          </span>
        );
      })}
    </div>
  );
}
