---
name: verify-before-assert
description: Use before claiming any fact about RunRender code or docs - names the falsifier, forces the check, and blocks narrow-search conclusions, uncounted doc numbers and mis-attributed test results.
---

# Verify before assert

Use this when about to state a fact about this repository: what code does, what exists,
what a number is, which test failed. The failure it prevents is not being wrong — it is
being **confidently narrow**. A search that proves nothing, reported as proof.

## The three assertions that need a check

### 1. "X does not exist / is not implemented"

This is the most expensive claim and the one most often wrong, because it is derived from
absence of search results. Absence of a match is not absence of the thing.

Before saying it, answer in the message:
- What exact pattern did I search?
- What else could it be named? (search at least 2 synonyms)
- Did I search all of `src/` and `tests/`, or only one module?
- Could it exist under a different concept, not a different name?

Real failure: "Core has no concept of target" — stated after grepping for `target`.
`CoreEffectInstance.updateMovingTarget` existed the whole time. The concept was there;
the word was `MovingTarget`.

**Rule:** a negative claim needs a second search with different words and a statement of
both searches. One grep is never evidence of absence.

### 2. "The number is N"

Never repeat a count from a document. Count it.

Real failure: a doc claimed "19 classes / ~6300 lines" and the document itself said
"Rút số liệu tổng hợp chưa tái lập" three lines above the reuse. Actual `src/core` was
53,616 lines — off by 8.5x. The document had already disclaimed itself; nobody read far
enough.

**Rule:** any stat used in an argument gets recomputed in this session. State the command.

### 3. "The test caught it / the test passes"

A green suite proves nothing about whether the test **reaches** the changed code.

Real failure: reported "removing materialFrames() makes the test red" — the red came from a
different test in the same class. The test meant to catch it was asserting on a string the
test itself had built, never on writer output.

**Rule:** after a mutation, name which test went red and quote the assertion line. If the
fixture never enters the branch, the test cannot see the mutation — check the fixture
reaches it before trusting the result.

## Language rules

- "I did not find" — not "there is none"
- "The document says" — not "it is"
- "This test asserts X" — not "this is tested"
- "Measured N with command M" — not "approximately N"
- If unverified: say **unknown**, do not fill the gap with plausible detail

`DNA.md` models this correctly: it says "performance and production readiness are UNKNOWN"
and marks only 4 `[VERIFIED]` facts out of 680 lines. That restraint is the target.

## Checklist before sending a claim

1. Negative claim? Two searches, two wordings, scope named.
2. Number? Recounted this session with the command shown.
3. Test result? Red test named, assertion quoted, fixture path confirmed.
4. Doc-derived? Doc's own disclaimer read before reusing its content.
5. Inference? Labelled as inference, not as finding.

If a check costs one command and the claim is load-bearing, run it. The commands are cheap;
the wrong conclusion is not.
