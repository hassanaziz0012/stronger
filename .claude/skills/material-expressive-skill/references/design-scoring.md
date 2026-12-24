# Evidence-based design quality scoring

## Rubric

| Category | Weight |
| --- | ---: |
| Material foundations | 20 |
| Visual hierarchy and information architecture | 15 |
| Expressive intent and restraint | 15 |
| Interaction and state completeness | 10 |
| Adaptive layout | 10 |
| Accessibility and localization | 10 |
| Platform/API correctness | 10 |
| Verification evidence | 10 |
| **Total** | **100** |

For each category, use:
- \`pass\`: all relevant checks are supported by evidence.
- \`partial\`: some checks pass, but a limitation remains.
- \`fail\`: a material issue is confirmed.
- \`na\`: not applicable, with a clear reason.

Pass earns the full category weight, partial earns half, fail earns zero, and not-applicable categories are excluded from the denominator. The final score is normalized to the remaining applicable weight. A score with no applicable evidence is undefined and must not be presented as zero or 100.

## Interpretation

| Score | Interpretation |
| --- | --- |
| 90–100 | Strong evidence of release readiness; still review blockers and risks |
| 75–89 | Good foundation; address remaining high-impact gaps |
| 60–74 | Significant issues remain |
| Below 60 | Not ready for release without substantial work |

The score never overrides a critical blocker. A confirmed accessibility or task-completion blocker means the design is not ready, regardless of its numeric score.

## Evidence quality

Strong evidence references a file/line, exact screenshot and viewport, test command/result, measured contrast pair, supported API/documentation link, or a reproducible interaction. Statements such as "looks good" or "Material compliant" are not evidence.
