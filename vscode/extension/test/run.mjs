// Starts the installed VS Code with the extension and test/suite.ts, in a throwaway profile and folder.
import { runTests } from '@vscode/test-electron';
import * as esbuild from 'esbuild';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

await esbuild.build({ entryPoints: ['test/suite.ts'], bundle: true, outfile: 'out/suite.js', platform: 'node', format: 'cjs', external: ['vscode'], logLevel: 'warning' });
const work = mkdtempSync(join(tmpdir(), 'sqlab-vscode-'));
const profile = mkdtempSync(join(tmpdir(), 'sqlab-profile-'));
await runTests({
  vscodeExecutablePath: '/Applications/Visual Studio Code.app/Contents/MacOS/Code',
  extensionDevelopmentPath: resolve('.'),
  extensionTestsPath: resolve('out/suite.js'),
  launchArgs: [work, '--disable-extensions', '--user-data-dir', profile, '--skip-welcome', '--skip-release-notes'],
});
console.log(readFileSync(join(work, 'report.txt'), 'utf8'));
