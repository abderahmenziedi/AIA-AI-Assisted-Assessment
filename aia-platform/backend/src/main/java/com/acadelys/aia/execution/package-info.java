/**
 * Secure code execution orchestration (architecture doc §14, ADR-7).
 *
 * <p>This module owns the {@code code_runs} evidence table and the
 * asynchronous contract with the isolated runner service: it validates and
 * enqueues execution requests on behalf of the session runtime, stages the
 * candidate source in object storage, and ingests normalized results from
 * the result queue. It never executes code itself — execution happens in the
 * separate network-isolated runner ({@code runner/} at the repository root),
 * which receives only public ids, storage refs and limits.</p>
 *
 * <p>Authority split: the session module decides WHO may run WHAT (token →
 * session → step → question); this module decides HOW OFTEN (cooldown,
 * per-question budget, one in-flight run) and records WHAT HAPPENED.</p>
 */
package com.acadelys.aia.execution;
