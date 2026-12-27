/*
 * Loads a file from inside the installed Renovate package, for the checks next to this file.
 *
 * The checks ask Renovate's own code what the configuration does, instead of a copy of its
 * rules. That code is not a promised interface. Renovate may move or rename one of these
 * files in any release, and Node then fails with MODULE_NOT_FOUND on a path nobody here
 * maintains. So every internal file goes through 'internal' below. When the file or one of
 * the functions taken from it is missing, the check stops with a message that names the path,
 * the installed Renovate version, and whose problem it is.
 *
 * The workflow installs a fixed Renovate version, and Renovate raises that version in a pull
 * request of its own. So such a message turns up on that pull request, and not on an
 * unrelated day.
 */

const SCRIPT = require('node:path').basename(require.main?.filename ?? 'this check');

function installedVersion() {
  try {
    return require('renovate/package.json').version;
  } catch {
    return 'unknown';
  }
}

function stop(lines) {
  console.error(lines.join('\n'));
  process.exit(1);
}

function notInstalled() {
  try {
    require.resolve('renovate/package.json');
    return false;
  } catch {
    return true;
  }
}

/**
 * Returns the module 'renovate/<file>', and makes sure it has a function under each of the
 * given names.
 */
function internal(file, functions = []) {
  const spec = `renovate/${file}`;
  if (notInstalled()) {
    stop([
      `${SCRIPT} needs the npm package renovate, and it is not installed here.`,
      'Install the version which .github/workflows/checks.yaml names, then run the check again.',
    ]);
  }
  const version = installedVersion();
  const moved = [
    '',
    'This is internal to Renovate. It is not a promised interface, and this Renovate',
    'version moved or renamed it. Nothing in the configuration of this repository caused',
    `this. Find where it went in Renovate ${version}, and correct ${SCRIPT}.`,
  ];
  try {
    require.resolve(spec);
  } catch (error) {
    if (error.code !== 'MODULE_NOT_FOUND' && error.code !== 'ERR_PACKAGE_PATH_NOT_EXPORTED') {
      throw error;
    }
    stop([`Renovate ${version} has no file '${spec}'.`, ...moved]);
  }
  const loaded = require(spec);
  const missing = functions.filter((name) => typeof loaded[name] !== 'function');
  if (missing.length > 0) {
    stop([
      `'${spec}' of Renovate ${version} has no function ${missing.map((name) => `'${name}'`).join(', ')}.`,
      ...moved,
    ]);
  }
  return loaded;
}

module.exports = { internal };
