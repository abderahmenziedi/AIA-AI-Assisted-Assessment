/**
 * Application / candidate workspace (P10) — the recruiter decision surface.
 *
 * <p>This is an INTEGRATION module: it composes the existing candidate,
 * session, scoring, question and execution modules into one coherent
 * recruiter experience and owns only the two genuinely new record types —
 * internal application notes and the append-only hiring decision history.
 * It never re-implements scoring, session or evidence logic; every number
 * it serves comes from the P7–P9 tables through their own repositories.</p>
 *
 * <p>Dependency direction: workspace → candidate/session/scoring/question.
 * Nothing depends on this module, so the module graph stays acyclic.</p>
 */
package com.acadelys.aia.workspace;
