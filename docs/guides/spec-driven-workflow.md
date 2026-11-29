# Spec-Driven Workflow

How to use these docs every day so development stays fast and the docs stay true.

## 1. The loop

```mermaid
flowchart LR
  A[Pick next task<br/>tasks/phase-N.md] --> B[Read referenced<br/>spec sections]
  B --> C{Spec clear<br/>and correct?}
  C -- no --> D[Update spec / add ADR<br/>commit 'docs: …']
  D --> B
  C -- yes --> E[Write failing tests<br/>from acceptance criteria]
  E --> F[Implement until green]
  F --> G[Refactor + spotless:apply]
  G --> H[verify passes?]
  H -- no --> F
  H -- yes --> I[Tick task, commit<br/>'feat: Tx.yy …']
  I --> A
```

## 2. Rules

1. **The spec leads.** If you discover the spec is wrong or incomplete while coding, stop, fix the spec (small commit
   `docs: clarify FR-105 active-room fallback`), then continue. Never let code silently diverge.
2. **Every change is traceable.** Tasks reference FR/NFR/ADR ids; requirements list their tasks; commits reference tasks.
3. **Decisions get ADRs.** Anything that would make a future reader ask "why did they do it this way?" — a new
   library, a pattern, a trade-off — gets an ADR in [DECISIONS.md](../specs/DECISIONS.md). Takes 5 minutes.
4. **Scope creep goes to the parking lot.** New idea mid-task? Add it to [PARKING-LOT.md](../specs/PARKING-LOT.md)
   and keep going.
5. **One task at a time, small commits.** A task should take ≤ 1–2 days. If it is bigger, split it (T1.08a, T1.08b).

## 3. Definition of Ready (before starting a task)

- [ ] Referenced spec sections exist and have no open questions.
- [ ] Acceptance criteria are testable.
- [ ] Dependencies (earlier tasks) are done.

## 4. Definition of Done (before ticking a task)

- [ ] Behaviour matches the spec; spec updated if it changed.
- [ ] Tests for every acceptance criterion; `.\mvnw.cmd verify` is green.
- [ ] No TODOs without a task/parking-lot reference.
- [ ] Logging and error handling follow [coding-conventions](coding-conventions.md).
- [ ] Task ticked in the phase file; commit pushed (if a remote exists).

## 5. Adding a new requirement

1. Add a row to [01-requirements](../specs/01-requirements.md) with the next free id in the phase range
   (e.g. FR-120) and a MoSCoW priority.
2. Add/extend acceptance criteria (Gherkin) if behaviour is non-trivial.
3. Update protocol/API/data-model specs if the contract changes.
4. Add a task in the phase file and link both ways.

## 6. Working with Claude Code (or any AI assistant)

These docs are written to be good AI context. Effective prompts:

- *"Read docs/tasks/phase-1.md T1.05 and the spec sections it references. Implement it test-first. Do not change
  behaviour outside the spec; if the spec is ambiguous, ask me or propose a spec change first."*
- *"Review my implementation of T1.08 against ADR-005 and 02-architecture §4.2. List deviations."*
- *"I want to change X. Which specs, tasks and ADRs are affected?"*

Ask the assistant to **explain** any Java concept it uses that is new to you — the project's first goal is learning.

## 7. Spec review cadence

- End of each milestone: skim every spec touched; set status fields; fix drift.
- End of each phase: run the phase gate in [08-roadmap §5](../specs/08-roadmap.md#5-phase-gates-checked-before-starting-the-next-phase).
