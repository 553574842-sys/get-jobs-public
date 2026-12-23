import { test } from 'node:test'
import assert from 'node:assert/strict'
import { signingOptions } from './sign-mac.mjs'

test('distribution rejects missing/ad-hoc identities; the JVM gets only its required extra permissions', () => {
  for (const identity of ['', '-', 'Apple Development: Test']) {
    assert.throws(() => signingOptions('/tmp/GetJobs.app', { identity }), /Developer ID/)
  }
  const options = signingOptions('/tmp/GetJobs.app', { identity: 'Developer ID Application: Example (TEAM)' })
  assert.equal(options.identityValidation, true)
  const java = options.optionsForFile('/tmp/GetJobs.app/Contents/Resources/backend/runtime/bin/java')
  const electron = options.optionsForFile('/tmp/GetJobs.app')
  assert.ok(java.entitlements.includes('com.apple.security.cs.disable-library-validation'))
  assert.ok(!electron.entitlements.includes('com.apple.security.cs.disable-library-validation'))
  assert.equal(electron.hardenedRuntime, true)
  assert.equal(electron.timestamp, undefined)
  assert.equal(signingOptions('/tmp/GetJobs.app', { test: true }).identity, '-')
})
