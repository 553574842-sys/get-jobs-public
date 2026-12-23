import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { DatabaseSync } from 'node:sqlite'
import { Data, NtExecutable, NtExecutableResource, Resource } from 'resedit'
import { createIcons } from './create-icon.mjs'

const directory = path.dirname(fileURLToPath(import.meta.url))
const root = path.dirname(directory)
const require = createRequire(import.meta.url)
const releaseDirectory = path.join(directory, 'release')
const output = path.resolve(process.env.GETJOBS_DESKTOP_OUTPUT || path.join(releaseDirectory, 'GetJobs'))
if (!output.startsWith(releaseDirectory + path.sep)) throw new Error('Desktop output must stay inside desktop/release')
const generic = process.argv.includes('--generic')
const localSettings = path.join(output, 'GetJobs.local.json')
if (generic && fs.existsSync(localSettings)) throw new Error('Generic output contains local settings; choose a new output directory')
const resources = path.join(output, 'resources')
const backend = path.join(resources, 'backend')
const packagedUi = path.resolve(root, process.argv.includes('--package-only') && process.env.GETJOBS_DESKTOP_UI_DIRECTORY ||
  path.join('front', 'out'))
const javaHome = process.env.GETJOBS_JAVA_HOME || process.env.JAVA_HOME ||
  path.dirname(path.dirname(spawnSync('where.exe', ['java'], { encoding: 'utf8' }).stdout.trim().split(/\r?\n/)[0]))

function run(executable, args, options = {}) {
  const result = spawnSync(executable, args, { cwd: root, stdio: 'inherit', windowsHide: true, ...options })
  if (result.error) throw result.error
  if (result.status !== 0) throw new Error(`${executable} exited with ${result.status}`)
}

// All copied runtime assets are redistributable; user databases and profiles stay outside resources.
function createTemplate(destination) {
  if (fs.existsSync(destination)) fs.unlinkSync(destination)
  const localDatabase = path.join(root, 'db', 'getjobs.db')
  const source = new DatabaseSync(fs.existsSync(localDatabase) ? localDatabase
    : path.join(directory, 'getjobs.db.template'), { readOnly: true })
  const target = new DatabaseSync(destination)
  try {
    for (const { sql } of source.prepare("SELECT sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND sql IS NOT NULL").all()) target.exec(sql)
    for (const name of ['boss_option', 'liepin_option', 'job51_option', 'zhilian_option', 'boss_industry']) {
      if (!source.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?").get(name)) continue
      const columns = source.prepare(`PRAGMA table_info("${name}")`).all().map(row => row.name)
      const insert = target.prepare(`INSERT INTO "${name}" (${columns.map(column => `"${column}"`).join(',')}) VALUES (${columns.map(() => '?').join(',')})`)
      target.exec('BEGIN')
      for (const row of source.prepare(`SELECT * FROM "${name}"`).all()) insert.run(...columns.map(column => row[column]))
      target.exec('COMMIT')
    }
    for (const { sql } of source.prepare("SELECT sql FROM sqlite_master WHERE type='index' AND sql IS NOT NULL").all()) target.exec(sql)
    for (const name of ['config', 'cookie', 'ai', 'boss_config', 'boss_data', 'boss_blacklist', 'liepin_config', 'liepin_data', 'job51_config', 'job51_data', 'zhilian_config', 'zhilian_data', 'resume_documents', 'resume_reviews']) {
      if (!target.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?").get(name)) continue
      if (target.prepare(`SELECT COUNT(*) AS count FROM "${name}"`).get().count !== 0) throw new Error(`Template contains private records: ${name}`)
    }
  } finally { source.close(); target.close() }
}

if (!fs.existsSync(path.join(javaHome, 'bin', 'jlink.exe'))) throw new Error('请设置 JAVA_HOME 或 GETJOBS_JAVA_HOME，指向 JDK 21。')
await createIcons(resources)
console.log('Building desktop UI…')
if (!process.argv.includes('--package-only')) {
  run(process.execPath, ['scripts/build-desktop-ui.mjs'], { cwd: path.join(root, 'front') })
  run(process.execPath, ['scripts/copy-dist.mjs'], { cwd: path.join(root, 'front') })
  console.log('Building and checking backend…')
  // Windows .bat files require cmd; all arguments here are fixed build commands.
  run('cmd.exe', ['/d', '/c', 'gradlew.bat test bootJar installPatchrightDriver'], {
    env: { ...process.env, JAVA_HOME: javaHome, PATH: path.join(javaHome, 'bin') + path.delimiter + process.env.PATH },
  })
} else {
  for (const file of [path.join(packagedUi, 'resume.html'), path.join(root, 'build/libs/get_jobs-2.0.1.jar'),
    path.join(root, 'build/patchright-driver/package/cli.js')]) {
    if (!fs.existsSync(file)) throw new Error(`Missing prebuilt artifact: ${file}`)
  }
  console.log('Packaging previously built and checked UI/backend artifacts.')
}

const runtime = path.join(root, 'build', 'desktop-runtime')
const pythonDirectory = path.join(root, 'build', 'research-python')
if (!fs.existsSync(path.join(pythonDirectory, 'python.exe'))) {
  console.log('Downloading the embedded research runtime…')
  const download = await fetch('https://www.python.org/ftp/python/3.13.17/python-3.13.17-embed-amd64.zip')
  if (!download.ok) throw new Error('Unable to download the embedded research runtime')
  const archive = Buffer.from(await download.arrayBuffer())
  if (createHash('sha256').update(archive).digest('hex') !== '9e35319bffedab8b36ad44d8f377cb4f1733bcec257a0b6d04d94f01486ddb38')
    throw new Error('Embedded research runtime checksum mismatch')
  const archivePath = path.join(root, 'build', 'python-3.13.17-embed-amd64.zip')
  fs.writeFileSync(archivePath, archive)
  run('powershell.exe', ['-NoProfile', '-Command',
    'Expand-Archive -LiteralPath $env:GETJOBS_PYTHON_ARCHIVE -DestinationPath $env:GETJOBS_PYTHON_OUTPUT'], {
    env: { ...process.env, GETJOBS_PYTHON_ARCHIVE: archivePath, GETJOBS_PYTHON_OUTPUT: pythonDirectory },
  })
}
if (!fs.existsSync(path.join(runtime, 'bin', 'java.exe'))) {
  run(path.join(javaHome, 'bin', 'jlink.exe'), [
    '--add-modules', 'java.se,jdk.unsupported,jdk.crypto.ec,jdk.management,jdk.charsets,jdk.localedata',
    '--strip-debug', '--no-header-files', '--no-man-pages', '--compress=zip-6', '--output', runtime,
  ])
}
console.log('Packaging GetJobs.exe…')
fs.mkdirSync(backend, { recursive: true })
const electronDirectory = path.dirname(require('electron'))
fs.cpSync(electronDirectory, output, { recursive: true, filter: source => path.basename(source) !== 'electron.exe' })
fs.copyFileSync(path.join(electronDirectory, 'electron.exe'), path.join(output, 'GetJobs.exe'))
// Embed the same mark in the PE resources used by Explorer and Windows shortcuts.
const executablePath = path.join(output, 'GetJobs.exe')
const executable = NtExecutable.from(fs.readFileSync(executablePath), { ignoreCert: true })
const executableResources = NtExecutableResource.from(executable)
const iconGroups = Resource.IconGroupEntry.fromEntries(executableResources.entries)
if (iconGroups.length !== 1) throw new Error('Expected one Windows application icon group')
const icon = Data.IconFile.from(fs.readFileSync(path.join(resources, 'app-icon.ico')))
Resource.IconGroupEntry.replaceIconsForResource(executableResources.entries, iconGroups[0].id, iconGroups[0].lang, icon.icons.map(item => item.data))
executableResources.outputResource(executable)
fs.writeFileSync(executablePath, Buffer.from(executable.generate()))
const application = path.join(resources, 'app')
fs.mkdirSync(application, { recursive: true })
for (const name of ['package.json', 'main.cjs', 'runtime.cjs', 'workspace.cjs', 'research.cjs', 'codex.cjs', 'loading.html']) fs.copyFileSync(path.join(directory, name), path.join(application, name))
fs.mkdirSync(path.join(resources, 'research'), { recursive: true })
for (const name of ['panel.py', 'research.py', 'company_directory.py', 'reference_material.json', 'capability_library.json', 'industry_catalog.json']) {
  fs.copyFileSync(path.join(directory, 'research', name), path.join(resources, 'research', name))
}
fs.cpSync(pythonDirectory, path.join(backend, 'python'), { recursive: true })
fs.copyFileSync(path.join(root, 'front', 'public', 'logo.svg'), path.join(application, 'logo.svg'))
fs.cpSync(packagedUi, path.join(resources, 'ui'), { recursive: true })
fs.copyFileSync(path.join(root, 'build', 'libs', 'get_jobs-2.0.1.jar'), path.join(backend, 'getjobs.jar'))
fs.cpSync(runtime, path.join(backend, 'runtime'), { recursive: true })
fs.copyFileSync(process.execPath, path.join(backend, 'node.exe'))
fs.copyFileSync(path.join(root, 'LICENSE'), path.join(output, 'LICENSE.getjobs.txt'))
fs.cpSync(path.join(root, 'build', 'patchright-driver', 'package'), path.join(backend, 'patchright-driver', 'package'), { recursive: true })
createTemplate(path.join(backend, 'getjobs.db.template'))
// This local pointer preserves the current user's data without embedding it in the application.
if (!generic && !fs.existsSync(localSettings)) fs.writeFileSync(localSettings, JSON.stringify({ dataDirectory: root }, null, 2))
fs.copyFileSync(path.join(directory, generic ? 'README-generic.md' : 'README.md'), path.join(output, '使用说明.md'))
console.log(`Ready: ${path.join(output, 'GetJobs.exe')}`)
