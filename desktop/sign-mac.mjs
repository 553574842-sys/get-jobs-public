import fs from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'

export function signingOptions(app, { test = false, identity = process.env.MAC_SIGN_IDENTITY, keychain = process.env.MAC_SIGN_KEYCHAIN } = {}) {
  if (!test && !identity?.startsWith('Developer ID Application: ')) {
    throw new Error('正式发行需要 Developer ID Application 签名证书')
  }
  return {
    app: path.resolve(app), identity: test ? '-' : identity, keychain,
    platform: 'darwin', type: 'distribution', identityValidation: !test,
    preAutoEntitlements: false, preEmbedProvisioningProfile: false,
    optionsForFile(file) {
      const entitlements = ['com.apple.security.cs.allow-jit']
      if (file.endsWith('/backend/runtime/bin/java')) {
        // The bundled JVM generates code and loads SQLite JNI extracted from its JAR.
        entitlements.push('com.apple.security.cs.allow-unsigned-executable-memory', 'com.apple.security.cs.disable-library-validation')
      }
      return { entitlements, hardenedRuntime: true, ...(test ? { timestamp: 'none' } : {}) }
    },
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  try {
    if (process.platform !== 'darwin' || process.arch !== 'arm64') throw new Error('请在 Apple Silicon macOS 构建机上运行')
    const app = process.argv[2]
    if (!app?.endsWith('.app') || !fs.statSync(app).isDirectory()) throw new Error('缺少完整的 .app 路径')
    const options = signingOptions(app, { test: process.argv.includes('--test') })
    const { sign } = await import('@electron/osx-sign')
    await sign(options)
    console.log(process.argv.includes('--test') ? 'Local test signature applied; not for distribution.' : 'Developer ID signing completed.')
  } catch (error) {
    // Signing errors can contain keychain details; keep CI output limited.
    console.error('Mac signing failed. Check the signing identity, keychain and nested runtime signatures.')
    process.exitCode = 1
  }
}
