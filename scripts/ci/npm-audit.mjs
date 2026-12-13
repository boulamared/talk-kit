#!/usr/bin/env node
// Fails on any high or critical advisory in the frontend's production dependencies, except those accepted in
// scripts/ci/npm-audit-allow.json with a reason and an expiry date. npm audit has no ignore file of its own.
// Run from the repository root: node scripts/ci/npm-audit.mjs
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";

const allow = JSON.parse(readFileSync(new URL("./npm-audit-allow.json", import.meta.url), "utf8"));
const today = new Date().toISOString().slice(0, 10);
const accepted = new Map(allow.filter((a) => a.expires >= today).map((a) => [a.advisory, a]));
for (const a of allow.filter((a) => a.expires < today)) console.log(`Expired acceptance, checked again: ${a.advisory}`);

let out;
try {
  out = execFileSync("npm", ["audit", "--omit=dev", "--json"], { cwd: "frontend", encoding: "utf8" });
} catch (e) {
  out = e.stdout; // npm audit exits 1 when it finds anything
}
const report = JSON.parse(out);
if (report.error) throw new Error(`npm audit failed: ${JSON.stringify(report.error)}`);

const blocking = new Map();
for (const v of Object.values(report.vulnerabilities ?? {})) {
  for (const via of v.via) {
    if (typeof via !== "object" || !["high", "critical"].includes(via.severity)) continue;
    const id = via.url?.split("/").pop();
    if (accepted.has(id)) console.log(`Accepted until ${accepted.get(id).expires}: ${id} in ${via.name} (${accepted.get(id).reason})`);
    else blocking.set(id, `${via.severity}: ${via.name} ${via.range}: ${via.title} ${via.url}`);
  }
}
if (blocking.size) {
  console.log(`\n${blocking.size} high or critical advisories:`);
  for (const line of blocking.values()) console.log(`  ${line}`);
  process.exit(1);
}
console.log("No high or critical advisories left in the production dependencies.");
