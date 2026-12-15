import { CALL_AUDIO_IN_RATE, CALL_AUDIO_OUT_RATE } from "@shared/liveVoice";
import captureWorkletUrl from "../voice/captureWorklet.js?url";

/**
 * A call's audio in the window (docs/live-voice.md, "Audio"). The
 * microphone is opened with the browser's echo canceller on, and the voice
 * plays in this same window, so the canceller hears what it must take out
 * of the microphone: without it the voice hears itself and cuts itself off.
 * Speech lives only in these buffers and is never kept.
 */

/** How much speech one piece sent to the first mate's computer holds. */
const PIECE_MS = 100;

/** Float samples in [-1, 1] as 16-bit little-endian PCM, base64. */
export function pcm16Base64(samples: Float32Array): string {
  const bytes = new Uint8Array(samples.length * 2);
  const view = new DataView(bytes.buffer);
  for (let i = 0; i < samples.length; i++) {
    const sample = Math.max(-1, Math.min(1, samples[i] ?? 0));
    view.setInt16(i * 2, sample < 0 ? sample * 0x8000 : sample * 0x7fff, true);
  }
  let text = "";
  for (let i = 0; i < bytes.length; i += 0x8000)
    text += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(text);
}

/** 16-bit little-endian PCM, base64, as float samples. */
export function base64Pcm16(pcm: string): Float32Array {
  const text = atob(pcm);
  const samples = new Float32Array(Math.floor(text.length / 2));
  for (let i = 0; i < samples.length; i++) {
    const value = text.charCodeAt(i * 2) | (text.charCodeAt(i * 2 + 1) << 8);
    samples[i] = (value >= 0x8000 ? value - 0x10000 : value) / 0x8000;
  }
  return samples;
}

/** The microphone for a call: 16 kHz mono pieces of about a tenth of a second. */
export class CallCapture {
  private stream: MediaStream | null = null;
  private ctx: AudioContext | null = null;

  /** The constraints the microphone opens with; the canceller is what keeps the voice from hearing itself. */
  static readonly constraints: MediaTrackConstraints = {
    channelCount: 1,
    echoCancellation: true,
    noiseSuppression: true,
    autoGainControl: true,
  };

  async start(send: (pcm: string) => void): Promise<void> {
    try {
      this.stream = await navigator.mediaDevices.getUserMedia({
        audio: CallCapture.constraints,
        video: false,
      });
      // Chromium resamples the microphone to the context's rate, so pieces need no resampling here.
      const ctx = new AudioContext({
        sampleRate: CALL_AUDIO_IN_RATE,
        sinkId: { type: "none" },
      } as AudioContextOptions);
      this.ctx = ctx;
      await ctx.audioWorklet.addModule(captureWorkletUrl);
      const source = ctx.createMediaStreamSource(this.stream);
      const node = new AudioWorkletNode(ctx, "infinitary-capture", {
        numberOfInputs: 1,
        numberOfOutputs: 1,
        channelCount: 1,
        channelCountMode: "explicit",
      });
      const pieceSamples = Math.round((CALL_AUDIO_IN_RATE * PIECE_MS) / 1000);
      let held: Float32Array[] = [];
      let heldSamples = 0;
      node.port.onmessage = (event) => {
        const frame = event.data as Float32Array;
        held.push(frame);
        heldSamples += frame.length;
        if (heldSamples < pieceSamples) return;
        const piece = new Float32Array(heldSamples);
        let at = 0;
        for (const part of held) {
          piece.set(part, at);
          at += part.length;
        }
        held = [];
        heldSamples = 0;
        send(pcm16Base64(piece));
      };
      source.connect(node);
      // The node must reach the destination to run; the microphone is never played back.
      const mute = ctx.createGain();
      mute.gain.value = 0;
      node.connect(mute);
      mute.connect(ctx.destination);
      await ctx.resume().catch(() => {});
    } catch (error) {
      this.stop();
      throw error;
    }
  }

  stop(): void {
    for (const track of this.stream?.getTracks() ?? []) track.stop();
    this.stream = null;
    void this.ctx?.close().catch(() => {});
    this.ctx = null;
  }
}

/** The voice's speech, played in order as it comes, and cut when the captain talks over it. */
export class CallPlayback {
  private ctx: AudioContext | null = null;
  private next = 0;
  private readonly playing = new Set<AudioBufferSourceNode>();

  private context(): AudioContext {
    this.ctx ??= new AudioContext({ sampleRate: CALL_AUDIO_OUT_RATE });
    return this.ctx;
  }

  play(pcm: string): void {
    const samples = base64Pcm16(pcm);
    if (samples.length === 0) return;
    const ctx = this.context();
    const buffer = ctx.createBuffer(1, samples.length, CALL_AUDIO_OUT_RATE);
    buffer.copyToChannel(samples as Float32Array<ArrayBuffer>, 0);
    const source = ctx.createBufferSource();
    source.buffer = buffer;
    source.connect(ctx.destination);
    const at = Math.max(ctx.currentTime, this.next);
    source.start(at);
    this.next = at + buffer.duration;
    this.playing.add(source);
    source.onended = () => this.playing.delete(source);
  }

  /** Whether speech is still queued to play. */
  get speaking(): boolean {
    return this.playing.size > 0;
  }

  cut(): void {
    for (const source of this.playing) source.stop();
    this.playing.clear();
    this.next = 0;
  }

  stop(): void {
    this.cut();
    void this.ctx?.close().catch(() => {});
    this.ctx = null;
  }
}
