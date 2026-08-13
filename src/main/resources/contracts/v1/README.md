# Contract v1

`1.0` is the phase-1 structured-contract baseline. JSON Schema is the boundary-validation source of truth; Java records provide provider-neutral compile-time views.

Each capability has an input schema and an output envelope schema. Answer evaluation and action suggestion remain separate logical contracts even though `evaluation-and-suggestion.schema.json` records the DEC-04 physical-call shape. The application injects IDs, versions and envelope metadata; a model never selects a final action or advances interview state.

`$comment` documents cross-object rules that JSON Schema cannot express. `ContractReferenceValidator` and `CapabilityCatalogValidator` enforce those rules after schema validation.
