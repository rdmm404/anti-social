// A line-by-line JS runtime for tests: stands in for the apps' j2v8 where there's only node.
const vm = require('vm');
const ctx = vm.createContext({ console });
require('readline').createInterface({ input: process.stdin }).on('line', (line) => {
  const m = JSON.parse(line);
  let out = {};
  try {
    if (m.op === 'set') ctx[m.name] = m.value;
    else if (m.op === 'clear') ctx[m.name] = undefined;
    else if (m.op === 'take') { out.value = typeof ctx[m.name] === 'string' ? ctx[m.name] : null; ctx[m.name] = undefined; }
    else if (m.op === 'run') { const v = vm.runInContext(m.script, ctx); out.value = typeof v === 'string' ? v : null; }
  } catch (e) { out.error = String(e && e.stack || e); }
  process.stdout.write(JSON.stringify(out) + '\n');
});
