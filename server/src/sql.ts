type Value = string | number | null;

/** Prepares a statement with `:name` values: D1 binds by number only, and the social ones are long. */
export function named(db: D1Database, sql: string, values: Record<string, Value>): D1PreparedStatement {
  const bound: Value[] = [];
  const positions = new Map<string, number>();
  const text = sql.replace(/:([a-z]+)\b/g, (_, name: string) => {
    let position = positions.get(name);
    if (position === undefined) {
      const value = values[name];
      if (value === undefined) throw new Error(`No value for :${name}`);
      position = bound.push(value);
      positions.set(name, position);
    }
    return `?${position}`;
  });
  return db.prepare(text).bind(...bound);
}
