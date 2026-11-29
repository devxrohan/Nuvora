export const minimumAndroid = 8;
export const abiNames = {
  'arm64-v8a': 'ARM64', 'armeabi-v7a': 'ARM 32-bit',
  x86_64: 'x86_64', x86: 'x86', universal: 'Universal',
};

export function classifyDevice(agent, hints = {}) {
  const android = hints.platform?.toLowerCase() === 'android' || /\bAndroid\b|\bAFT[A-Z0-9]+\b/i.test(agent);
  if (!android) return { android: false };
  const tv = /\bAFT[A-Z0-9]+\b|\bAndroid TV\b|\bGoogle TV\b|\bBRAVIA\b|\bSHIELD Android TV\b/i.test(agent);
  const reported = agent.match(/\bAndroid\s+(\d+(?:\.\d+){0,2})/i)?.[1];
  const detailed = /^(?!0(?:\.|$))\d+(?:\.\d+){0,2}$/.test(hints.platformVersion ?? '') ? hints.platformVersion : undefined;
  // Chromium's reduced UA uses the placeholder Android 10 across newer phones.
  const version = detailed ?? (/Android 10; K\)/i.test(agent) ? undefined : reported);
  const major = version ? Number(version.split('.')[0]) : undefined;
  const legacy = /\b(?:aarch64|arm64-v8a|arm64)\b/i.test(agent) ? 'arm64-v8a'
    : /\b(?:armv7l|armeabi-v7a)\b/i.test(agent) ? 'armeabi-v7a'
      : /\b(?:x86_64|amd64)\b/i.test(agent) ? 'x86_64'
        : /\b(?:i[3-6]86|x86)\b/i.test(agent) ? 'x86' : undefined;
  const arch = hints.architecture?.toLowerCase();
  const bits = hints.bitness;
  const abi = arch === 'arm' && bits === '64' ? 'arm64-v8a'
    : arch === 'arm' && bits === '32' ? 'armeabi-v7a'
      : arch === 'x86' && bits === '64' ? 'x86_64'
        : arch === 'x86' && bits === '32' ? 'x86' : legacy;
  return { android, tv, version, abi, unsupported: major !== undefined && major < minimumAndroid };
}

export function releasePackages(release) {
  const packages = new Map();
  if (release?.draft || release?.prerelease || !/^v?\d+\.\d+\.\d+$/i.test(release?.tag_name ?? '')) return packages;
  const prefix = 'https://github.com/devxrohan/Nuvora/releases/download/';
  for (const asset of Array.isArray(release.assets) ? release.assets : []) {
    if (asset.state !== 'uploaded' || !/\.apk$/i.test(asset.name ?? '')) continue;
    if (asset.browser_download_url !== prefix + encodeURIComponent(release.tag_name) + '/' + encodeURIComponent(asset.name)) continue;
    const name = asset.name.toLowerCase().replace('arm64_v8a', 'arm64-v8a').replace('armeabi_v7a', 'armeabi-v7a').replace('x86-64', 'x86_64');
    const abi = Object.keys(abiNames).find(key => new RegExp('(?:^|[-_.])' + key + '(?=[-.]|$)').test(name));
    if (abi && !packages.has(abi)) packages.set(abi, asset);
  }
  return packages;
}

export function recommendedPackage(device, packages) {
  if (!device.android || device.unsupported) return undefined;
  if (device.abi && packages.has(device.abi)) return device.abi;
  return packages.has('universal') ? 'universal' : undefined;
}
