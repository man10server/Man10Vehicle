// エンジン音のファイルを合成する。使い方: node engine.mjs 出力フォルダ
// 一定の回転数で回る 4 気筒エンジンの短い音を、低い回転用と高い回転用に 3 つずつ WAV で書き出す。
// 前後はなめらかに消してあり、半分ずつ重ねて鳴らすとつながって聞こえる（EngineSound.kt）。
import fs from 'fs';
const SR = 44100;
let seed = 7; const rnd = () => ((seed = (seed * 1664525 + 1013904223) >>> 0) / 2 ** 32);
// 高さ f の響きだけを取り出す（2 次の共振フィルター）。
function reson(x, f, q) { const w = 2 * Math.PI * f / SR, a = Math.sin(w) / (2 * q), a0 = 1 + a, c = -2 * Math.cos(w); let x1 = 0, x2 = 0, y1 = 0, y2 = 0; return x.map(v => { const y = (a * v - a * x2 - c * y1 - (1 - a) * y2) / a0; x2 = x1; x1 = v; y2 = y1; y1 = y; return y; }); }
function lowpass(x, f) { const k = 1 - Math.exp(-2 * Math.PI * f / SR); let y = 0; return x.map(v => (y += k * (v - y))); }
function highpass(x, f) { const l = lowpass(x, f); return x.map((v, i) => v - l[i]); }
function engine({ rpm, seconds, formants, rasp, drive, cutoff, uneven }) {
	const pre = 0.25, n = Math.round((seconds + pre) * SR), pulses = new Float64Array(n), noise = new Float64Array(n);
	const gap = SR * 60 / rpm / 2; // 4 気筒なので、1 回転に 2 回爆発する
	const strength = [1, 1 - uneven, 1 - uneven * 0.3, 1 - uneven * 0.75]; // 気筒ごとに、音の強さを少しずつ変える
	for (let t = rnd() * gap, k = 0; t < n; k++, t += gap * (1 + (rnd() - 0.5) * 0.025)) {
		const s = strength[k % 4] * (1 + (rnd() - 0.5) * 0.16), width = gap * 0.3;
		for (let i = Math.floor(t); i < Math.min(n, t + gap * 1.5); i++) {
			const u = (i - t) / width; if (u < 0) continue;
			pulses[i] += s * (u < 1 ? Math.sin(Math.PI * u) ** 1.5 : 0) - s * 0.35 * (u > 1 && u < 2.6 ? Math.sin(Math.PI * (u - 1) / 1.6) : 0);
			noise[i] += s * (rnd() - 0.5) * 2 * Math.exp(-u * 1.3);
		}
	}
	const source = pulses.map((v, i) => v + rasp * noise[i]);
	let out = lowpass(source, cutoff * 0.5).map(v => v * 0.9);
	for (const [f, q, g] of formants) { const r = reson(source, f, q); out = out.map((v, i) => v + g * r[i]); }
	out = highpass(lowpass(lowpass(out, cutoff), cutoff * 1.6), 45);
	const cutAt = Math.round(pre * SR); out = out.slice(cutAt);
	const rms = Math.sqrt(out.reduce((a, v) => a + v * v, 0) / out.length); out = out.map(v => Math.tanh(v / rms * drive));
	const level = Math.sqrt(out.reduce((a, v) => a + v * v, 0) / out.length);
	return out.map((v, i) => v / level * 0.25 * Math.sin(Math.PI * (i + 0.5) / out.length));
}
function wav(file, x) { const b = Buffer.alloc(44 + x.length * 2); b.write('RIFF', 0); b.writeUInt32LE(36 + x.length * 2, 4); b.write('WAVEfmt ', 8); b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22); b.writeUInt32LE(SR, 24); b.writeUInt32LE(SR * 2, 28); b.writeUInt16LE(2, 32); b.writeUInt16LE(16, 34); b.write('data', 36); b.writeUInt32LE(x.length * 2, 40); x.forEach((v, i) => b.writeInt16LE(Math.round(Math.max(-1, Math.min(1, v)) * 32767), 44 + i * 2)); fs.writeFileSync(file, b); }
// 回転数と長さを変えるときは、EngineSound.kt の値も揃える。
const VOICES = {
	low: { rpm: 1800, seconds: 0.3, formants: [[110, 2.5, 1.3], [260, 3, 0.9], [620, 4, 0.5], [1500, 3, 0.18]], rasp: 0.22, drive: 0.8, cutoff: 2600, uneven: 0.3 },
	high: { rpm: 4600, seconds: 0.4, formants: [[230, 2.5, 0.9], [520, 3, 1.0], [1150, 4, 0.75], [2600, 3, 0.4]], rasp: 0.3, drive: 1.1, cutoff: 5200, uneven: 0.22 },
};
function grains(voices = VOICES) { seed = 7; return Object.fromEntries(Object.entries(voices).map(([n, v]) => [n, [0, 1, 2].map(() => engine(v))])); }
const dir = process.argv[2];
fs.mkdirSync(dir, { recursive: true });
for (const [name, list] of Object.entries(grains())) list.forEach((x, i) => wav(`${dir}/${name}_${i + 1}.wav`, x));
