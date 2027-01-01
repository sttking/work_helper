# Ontology Edits: TypeScript API

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: functions
- **Doc URL**: https://www.palantir.com/docs/foundry/functions/api-ontology-edits
- **Captured at**: 2026-01-01
- **Topics**: ontology edits, TypeScript API, OntologyEditFunction, kinetic layer, property updates, link manipulation, object creation, object deletion, edit batching, read-after-write consistency


## Summary
A TypeScript Functions API reference that implements Palantir Foundry's Kinetic Layer at the code level. It explains, with code examples, how to create, modify, and delete Ontology objects using the `@OntologyEditFunction()` + `@Edits()` decorators, property update patterns, link manipulation (SingleLink/MultiLink), the edit batching/collapsing mechanism, and read-after-write consistency within a function.

## Snapshot context
Where [「Action Types: Webhooks」](260101_action_types_webhooks.md) covered the Kinetic Layer's external-system integration mechanism, this document shows the concrete programming model for changing the Ontology's **internal** state. A function written with this API becomes the basis of a Function-backed Action, and once connected to an Action Type it becomes the actual logic of the Kinetic behavior that a user executes.

## Key Insights

### Decorator-based edit declaration
```typescript
import { OntologyEditFunction, Edits } from "@foundry/functions-api";
import { Objects, Employee } from "@foundry/ontology-api";

@OntologyEditFunction()
@Edits([Employee])
public updateLastName(employee: Employee, newName: string): void {
    employee.lastName = newName;
}
```
- `@OntologyEditFunction()`: declares that this function modifies the Ontology
- `@Edits([ObjectType1, ObjectType2])`: explicitly declares the object types to be modified — always required since static analysis can fail
- The return type must be `void` or `Promise<void>`

### Property update patterns
- **Simple properties**: direct assignment (`employee.lastName = newName`)
- **Array properties**: returned as `ReadOnlyArray`, so the copy → modify → reassign pattern is required
  ```typescript
  let copy = [...myObject.myArrayProperty];
  copy.push(newItem);
  myObject.myArrayProperty = copy;
  ```
- **Primary key**: the primary key property of an existing object cannot be modified

### Link manipulation (relationship editing)

| Link type | Set | Clear |
|-----------|------|------|
| **SingleLink** (1:1, N:1) | `supervisor.set(newSupervisor)` | `supervisor.clear()` |
| **MultiLink** (1:N, M:N) | `reports.add(newReport)` | `reports.remove(oldReport)` |

### Object creation and deletion
```typescript
// Create — pass the primary key as the argument
const newTicket = Objects.create().ticket(ticketId);
newTicket.dueDate = LocalDate.now().plusDays(7);

// Delete
ticket.delete();
```

### Edit batching (Edit Collapsing)
The runtime automatically collapses multiple edits:
- Object creation + property setting → a single Create edit (including the properties)
- Multiple property updates → a single Update edit
- Object deletion → removes the prior edit history for that object
- Edits are kept **only if the whole function succeeds** (atomicity)

### Read-After-Write consistency
Reading a property modified within the same function execution returns the updated value:
```typescript
airplane.departureTime = newTime;
console.log(airplane.departureTime); // → newTime
```
A deleted object is immediately removed from `Objects.search()` results.

### Helper functions
A helper function without the `@OntologyEditFunction()` decorator can also make edits — the changes are captured in the parent function's edit store.

## Practical Takeaways
- Internal state changes in the Kinetic Layer follow a hybrid model of **declarative decorators + imperative assignment**: what to modify is declarative (`@Edits`), how to modify it is imperative (`=`, `.set()`, `.add()`)
- Since edit collapsing optimizes automatically, the developer writes edits in semantic units and the runtime batches them efficiently
- Atomic-execution guarantee — if an exception occurs in the middle of a function, all edits are rolled back
- When a function written with this API is connected to a Function-backed Action, it becomes the substance of the Kinetic behavior a user executes with a single click in the UI

## Related Posts
- [The Ontology System](260101_ontology_system_architecture.md)
- [Shifting the Enterprise Ontology Paradigm: From the Semantic Web to Palantir](../../ontology/251225_blog_enterprise_ontology_paradigm_semantic_web_to_palantir.md)

## Competitive read

The programming model behind [Action Types: Webhooks](260101_action_types_webhooks.md)'s external half — and its one load-bearing detail is a choice on a design axis this directory has already met once.

(1) **⭐ `@Edits([...])` is a *declared* dependency set, and the doc says why: "static analysis can fail."** The author announces which object types a function may edit; impact is stated, not computed from the code. This is the second instance of the axis in this directory: `semantic_version` in [Incremental transforms](260301_foundry_incremental_transforms_code_patterns.md) is likewise a hand-bumped correctness dependency whose failure mode is silent wrong output. An honest limit on the comparison: TypeScript over an arbitrary object graph is a harder static-analysis target than SQL over a known catalog, so Foundry's concession is not obviously avoidable at its scale — which is exactly why the transferable claim is **narrow**: derive the dependency set wherever the language makes it derivable, because a declared one rots at whatever rate people forget. The question: whether a dependency set (what a rename cascades into, what a retriever index was built from) is declared by its author or derived from the artifact. → `docs/spec/semantic_layer.md`, `docs/spec/semantic_layer_retrieval.md`.

(2) **Atomicity at the function: edits survive only if the whole function succeeds, and multiple edits to one object collapse into a single Create or Update.** A clean rollback per execution — an agent making twelve edits gets one atomic unit. The question: what the unit of a write is — one function execution, or a coarser and later unit such as a reviewable proposal on a frozen branch — and at which of these a person is surfaced before anything lands. → `docs/spec/sl_version.md`, `docs/spec/mcp_server_forward.md`.

(3) **A typed per-edit SDK is the programmatic write axis** — every ontology change is a function call in a language with a type checker, which is what makes "operate changes through code review" available. [The dbt capture](../dbt/260814_latest_yaml_metrics_spec.md) raises the same axis from the codemod side. The question: whether a programmatic write path is a per-edit transform or a whole-state declaration, and whether what a per-edit SDK adds over branch-and-review is review at all, or third-party authorship — a packaging question rather than a review one. → `docs/spec/semantic_layer.md`, `docs/spec/sl_version.md`.

(4) **_DEFER on the kinetic half — the subject is domain mutation (object create/delete, link set/clear, read-after-write consistency), a write model with no product spec of its own (`docs/spec/`); the nearest surface is `docs/spec/mcp_client.md`._** The one thing that transfers without the write model is (1).
