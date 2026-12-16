#!/usr/bin/env bash
# key-scope.sh [<repository>]
#
# Shows, from the workflows themselves, where the release key can reach. GitHub hands a secret
# only to a job whose workflow text names it, and an environment's secrets only to a job bound
# to that environment, so the text is enough. Refuses, naming the file and line, unless:
#   - the key's secrets, RELEASE_KEYSTORE_BASE64 and RELEASE_STORE_PASSWORD, are named only in
#     the env of the step "Sign the release", in publish-release.yml's one job bound to the
#     release environment;
#   - no secret is read by a computed name, handed on all at once (toJSON(secrets)) or to another
#     workflow (secrets: inherit), and the old ZUMROS_RELEASE_* secrets are named nowhere;
#   - that job uses only actions/checkout, actions/download-artifact and actions/upload-artifact,
#     runs no Gradle, no container and no shell tracing, and its workflow starts only by hand;
#   - every workflow sets its token's permissions, and only publish-release.yml's job publish
#     writes, and only contents;
#   - no workflow is started by pull_request_target or workflow_run, which run with secrets for
#     changes that are not merged;
#   - no release script turns on shell tracing, which would print what it handles.
# It reads YAML as the workflows here are written: block style, one value to a line. It refuses
# what it cannot read so: an anchor, alias or tag, a value that goes on past its line, a tab in
# the indentation.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=${1:-$(cd "$here/../.." && pwd)}
exec python3 -I - "$root" <<'PY'
import os
import re
import sys

root = sys.argv[1]
WORKFLOWS = os.path.join(root, ".github", "workflows")
SCRIPTS = os.path.join(root, "tools", "release")
RELEASE_WORKFLOW = "publish-release.yml"
ENVIRONMENT = "release"
SIGN_STEP = "Sign the release"
SIGNING = ("RELEASE_KEYSTORE_BASE64", "RELEASE_STORE_PASSWORD")
SIGN_ACTIONS = ("actions/checkout", "actions/download-artifact", "actions/upload-artifact")
WRITER = (RELEASE_WORKFLOW, "publish", "contents")
UNSAFE_TRIGGERS = ("pull_request_target", "workflow_run")

KEY = re.compile(r"""(?P<key>[A-Za-z0-9_][A-Za-z0-9_.\-]*|"[^"\\]*"|'[^']*')[ \t]*:(?:[ \t]+(?P<rest>.*))?""")
BLOCK = re.compile(r"[|>](?:[1-9][+-]?|[+-][1-9]?)?")
EXPRESSION = re.compile(r"\$\{\{(.*?)\}\}", re.S)
TRACING = re.compile(r"\bset\s+-[A-Za-z]*x|\bxtrace\b|\bbash\s+-[A-Za-z]*x\b|BASH_XTRACEFD|SHELLOPTS")
GRADLE = re.compile(r"gradlew|\bgradle\b", re.I)

violations = []


def refuse(name, line, reason):
    where = f"{name}:{line}" if line else name
    if (where, reason) not in violations:
        violations.append((where, reason))


def unquote(value):
    if value is None:
        return None
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
        return value[1:-1]
    return value


def scalar(rest):
    """The value on a line, without its comment: (value, None) or (None, why it cannot be read)."""
    rest = rest.strip()
    if not rest or rest.startswith("#"):
        return None, None
    if rest[0] in "&*!" or rest.startswith("<<"):
        return None, "an anchor, alias or tag"
    if rest[0] in "\"'":
        quote, i = rest[0], 1
        while i < len(rest):
            if quote == '"' and rest[i] == "\\":
                i += 2
                continue
            if rest[i] == quote:
                if quote == "'" and rest[i + 1:i + 2] == "'":
                    i += 2
                    continue
                break
            i += 1
        else:
            return None, "a quoted value that goes on past its line"
        after = rest[i + 1:].strip()
        if after and not after.startswith("#"):
            return None, "text after a quoted value"
        return rest[:i + 1], None
    if rest[0] in "[{":
        depth, quote = 0, None
        for i, c in enumerate(rest):
            if quote:
                if c == quote:
                    quote = None
            elif c in "\"'":
                quote = c
            elif c in "[{":
                depth += 1
            elif c in "]}":
                depth -= 1
                if depth == 0:
                    after = rest[i + 1:].strip()
                    if after and not after.startswith("#"):
                        return None, "text after a flow collection"
                    flow = rest[:i + 1]
                    if re.search(r"[\[{,\s][&*!][^\s,\]}]", flow):
                        return None, "an anchor, alias or tag"
                    return flow, None
        return None, "a flow collection that goes on past its line"
    cut = re.search(r"[ \t]#", rest)
    return (rest[:cut.start()] if cut else rest).rstrip(), None


def read(path):
    """Every value of a workflow with the path of keys and list indexes that holds it."""
    entries, problems = [], []
    stack, counts = [], {}
    block = None
    last = None  # (column, an open key) of the line before

    def close():
        nonlocal block
        if block is not None:
            lines = block["lines"]
            while lines and not lines[-1][1].strip():
                lines.pop()
            if lines:
                entries.append({"path": block["path"], "line": lines[0][0], "kind": "block", "value": None,
                                "text": "\n".join(text for _, text in lines), "lines": lines})
        block = None

    with open(path, encoding="utf-8") as source:
        raw_lines = source.read().split("\n")
    for number, raw in enumerate(raw_lines, 1):
        body = raw.rstrip("\r")
        stripped = body.strip()
        lead = body[:len(body) - len(body.lstrip(" \t"))]
        if block is not None:
            if not stripped or len(lead) > block["column"]:
                block["lines"].append((number, body))
                continue
            close()
        if not stripped or stripped.startswith("#"):
            continue
        if "\t" in lead:
            problems.append((number, "a tab in the indentation"))
            continue
        column, content, item = len(lead), stripped, False
        if content == "---" and not entries and not stack:
            continue
        while content == "-" or content.startswith("- "):
            if last == (column, True):
                problems.append((number, "a list at its key's own indentation"))
            while stack and stack[-1][0] >= column:
                stack.pop()
            parent = tuple(element for _, element in stack)
            counts[parent] = counts.get(parent, 0) + 1
            stack.append((column, counts[parent] - 1))
            item = True
            rest = content[1:]
            column += 1 + len(rest) - len(rest.lstrip(" "))
            content = rest.lstrip(" ")
            last = None
        if not content or content.startswith("#"):
            continue
        match = KEY.fullmatch(content)
        if match:
            key = match.group("key")
            if key[0] in "\"'":
                key = key[1:-1]
            while stack and stack[-1][0] >= column:
                stack.pop()
            stack.append((column, key))
            value, problem = scalar(match.group("rest") or "")
            if problem:
                problems.append((number, problem))
                continue
            entry = {"path": tuple(element for _, element in stack), "line": number, "kind": "key",
                     "value": value, "text": value or ""}
            entries.append(entry)
            last = (column, value is None)
            if value is not None and BLOCK.fullmatch(value):
                entry["text"] = ""
                block = {"column": column, "path": entry["path"], "lines": []}
            continue
        if item:
            value, problem = scalar(content)
            if problem:
                problems.append((number, problem))
                continue
            entries.append({"path": tuple(element for _, element in stack), "line": number, "kind": "item",
                            "value": value, "text": value or ""})
            last = None
            continue
        problems.append((number, "a line that is neither a key nor a list item"))
    close()
    return entries, problems


def expressions(entry):
    """(line, text) of what GitHub evaluates in an entry: ${{ }} anywhere, and a whole if."""
    found = []
    if entry["kind"] == "block":
        lines = entry["lines"]
        starts, offset = [], 0
        for number, text in lines:
            starts.append((offset, number))
            offset += len(text) + 1
        for match in EXPRESSION.finditer(entry["text"]):
            line = max(number for start, number in starts if start <= match.start())
            found.append((line, match.group(1)))
    else:
        for match in EXPRESSION.finditer(entry["text"]):
            found.append((entry["line"], match.group(1)))
    if entry["path"] and entry["path"][-1] == "if" and entry["text"]:
        found.append((entry["line"], entry["text"]))
    return found


names = sorted(n for n in os.listdir(WORKFLOWS) if n.endswith((".yml", ".yaml"))) if os.path.isdir(WORKFLOWS) else []
if not names:
    print(f"key-scope: no workflows in {WORKFLOWS}", file=sys.stderr)
    sys.exit(1)

parsed = {}
for name in names:
    entries, problems = read(os.path.join(WORKFLOWS, name))
    for number, problem in problems:
        refuse(name, number, f"cannot be read here: {problem}")
    if not problems:
        parsed[name] = entries


def value_at(entries, path):
    for entry in entries:
        if entry["path"] == path and entry["kind"] == "key":
            return entry
    return None


def jobs_of(entries):
    seen = []
    for entry in entries:
        path = entry["path"]
        if len(path) >= 2 and path[0] == "jobs" and isinstance(path[1], str) and path[1] not in seen:
            seen.append(path[1])
    return seen


def step_name(entries, job, step):
    entry = value_at(entries, ("jobs", job, "steps", step, "name"))
    return unquote(entry["value"]) if entry else None


def triggers_of(entries):
    found = set()
    for entry in entries:
        path = entry["path"]
        if not path or path[0] != "on":
            continue
        if len(path) == 1 and entry["value"]:
            found |= set(re.findall(r"[A-Za-z_]+", entry["value"]))
        elif len(path) == 2 and isinstance(path[1], str):
            found.add(path[1])
        elif len(path) == 2 and entry["kind"] == "item" and entry["value"]:
            found.add(unquote(entry["value"]))
    return found


# The jobs bound to the release environment, and the one that may sign.
bound = []
for name, entries in parsed.items():
    for job in jobs_of(entries):
        short = value_at(entries, ("jobs", job, "environment"))
        long = value_at(entries, ("jobs", job, "environment", "name"))
        chosen = long if long is not None else short
        if chosen is None or chosen["value"] is None:
            continue
        if "${{" in chosen["value"]:
            refuse(name, chosen["line"], "chooses its environment when it runs: the release environment's secrets could reach it")
        elif unquote(chosen["value"]).lower() == ENVIRONMENT:
            signs = any(step_name(entries, job, e["path"][3]) == SIGN_STEP for e in entries
                        if len(e["path"]) >= 4 and e["path"][:3] == ("jobs", job, "steps"))
            bound.append((name, job, chosen["line"], signs))
for name, job, line, _ in bound:
    if name != RELEASE_WORKFLOW:
        refuse(name, line, "binds a job to the release environment outside publish-release.yml")
mine = sorted((b for b in bound if b[0] == RELEASE_WORKFLOW), key=lambda b: (not b[3], b[2]))
sign_job = mine[0][1] if mine else None
for name, job, line, _ in mine[1:]:
    refuse(name, line, f"a second job bound to the release environment ({job}): only the signing job may be")
if RELEASE_WORKFLOW not in names:
    refuse(RELEASE_WORKFLOW, None, "is missing: it holds the only job that may sign")
elif RELEASE_WORKFLOW in parsed and sign_job is None:
    refuse(RELEASE_WORKFLOW, None, "no job is bound to the release environment, so no job can hold the key's secrets")

named = []
for name, entries in parsed.items():
    if value_at(entries, ("permissions",)) is None:
        refuse(name, None, "sets no permissions for its token")
    on = value_at(entries, ("on",))
    triggers = triggers_of(entries)
    for trigger in UNSAFE_TRIGGERS:
        if trigger in triggers:
            refuse(name, on["line"] if on else None, f"is started by {trigger}, which runs with secrets for changes that are not merged")
    jobs = jobs_of(entries)

    for entry in entries:
        path = entry["path"]
        # Token permissions: write only where the release is made.
        if path and path[0] == "permissions":
            job, scopes = None, path[1:]
        elif len(path) >= 3 and path[0] == "jobs" and path[2] == "permissions":
            job, scopes = path[1], path[3:]
        else:
            job, scopes = None, None
        if scopes is not None:
            value = unquote(entry["value"]) if entry["value"] is not None else None
            granted = []
            if not scopes and value:
                if value == "write-all":
                    refuse(name, entry["line"], "grants every permission")
                granted = re.findall(r"([A-Za-z-]+)\s*:\s*write", value)
            elif len(scopes) == 1 and value == "write":
                granted = [scopes[0]]
            for scope in granted:
                if (name, job, scope) != WRITER:
                    refuse(name, entry["line"], f"grants {scope}: write; only the publishing job may write, and only contents")

        # Secrets handed to another workflow.
        if len(path) == 3 and path[0] == "jobs" and path[2] == "secrets":
            refuse(name, entry["line"], "hands secrets to another workflow")

        for line, expression in expressions(entry):
            for match in re.finditer(r"\bsecrets\b", expression, re.I):
                after = expression[match.end():].lstrip()
                if after.startswith("["):
                    refuse(name, line, "reads a secret by a computed name: name it, so that its reach can be checked")
                    continue
                if not after.startswith("."):
                    refuse(name, line, "hands on every secret at once")
                    continue
                secret = re.match(r"\.\s*([A-Za-z_][A-Za-z0-9_\-]*)", after)
                secret = secret.group(1).upper() if secret else ""
                if secret.startswith("ZUMROS_RELEASE_"):
                    refuse(name, line, f"names the old release secret {secret}: the key's secrets are {' and '.join(SIGNING)}, kept in the release environment")
                elif secret in SIGNING:
                    signing_step = (entry["kind"] == "key" and name == RELEASE_WORKFLOW and len(path) == 6
                                    and path[0] == "jobs" and path[1] == sign_job and path[2] == "steps"
                                    and path[4] == "env" and step_name(entries, path[1], path[3]) == SIGN_STEP)
                    if signing_step:
                        named.append((secret, line))
                    else:
                        refuse(name, line, f"names the release key's secret {secret} outside the signing step")

    if name != RELEASE_WORKFLOW or sign_job is None:
        continue
    # The job that holds the key: nothing in it but the workflow's own scripts and GitHub's actions.
    if triggers != {"workflow_dispatch"}:
        refuse(name, on["line"] if on else None, "the signing job's workflow must start only by hand (workflow_dispatch)")
    if value_at(entries, ("jobs", sign_job, "permissions")) is None:
        refuse(name, None, f"the signing job {sign_job} sets no permissions of its own")
    for entry in entries:
        path = entry["path"]
        in_job = len(path) >= 2 and path[:2] == ("jobs", sign_job)
        if not in_job and path[:3] != ("defaults", "run", "shell"):
            continue
        if path[2:3] in (("container",), ("services",)):
            refuse(name, entry["line"], "runs in a container or beside services, in the job that holds the release key")
        if path[-1] == "uses" and entry["value"] is not None:
            action = unquote(entry["value"]).split("@")[0].lower()
            if len(path) != 5 or action not in SIGN_ACTIONS:
                refuse(name, entry["line"], f"uses an action the signing job does not allow: {unquote(entry['value'])}")
        text = entry["text"]
        if GRADLE.search(text):
            refuse(name, entry["line"], "runs Gradle in the job that holds the release key")
        if path[-1] == "shell" and entry["value"] is not None:
            shell = unquote(entry["value"])
            if "-x" in shell or TRACING.search(shell):
                refuse(name, entry["line"], "turns on shell tracing, which would print what the step handles")
            elif shell != "bash":
                refuse(name, entry["line"], "uses a shell other than bash in the job that holds the release key")
        elif TRACING.search(text):
            refuse(name, entry["line"], "turns on shell tracing, which would print what the step handles")

# The release scripts: none traces what it runs. This script names the switches it looks for.
if os.path.isdir(SCRIPTS):
    for script in sorted(os.listdir(SCRIPTS)):
        if not script.endswith(".sh") or script.endswith("-test.sh") or script == "key-scope.sh":
            continue
        with open(os.path.join(SCRIPTS, script), encoding="utf-8") as source:
            for number, line in enumerate(source, 1):
                code = line.strip()
                if code and not code.startswith("#") and TRACING.search(code):
                    refuse(f"tools/release/{script}", number, "turns on shell tracing, which would print what it handles")

if violations:
    for where, reason in violations:
        print(f"key-scope: {where}: {reason}", file=sys.stderr)
    sys.exit(1)
if named:
    where = f'publish-release.yml, job {sign_job}, step "{SIGN_STEP}", bound to the release environment'
    reach = f"named only in {where} ({len(named)} references)"
else:
    reach = "named in no workflow"
print(f"key-scope: {len(names)} workflows read: the release key's secrets ({', '.join(SIGNING)}) are {reach}; "
      "every workflow sets its token's permissions, and only publish-release.yml's job publish writes, and only contents; "
      "none is started by pull_request_target or workflow_run; no release script traces what it runs")
PY
