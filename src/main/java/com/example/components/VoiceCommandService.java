package com.example.components;

import org.vosk.Model;
import org.vosk.Recognizer;

import javax.sound.sampled.*;
import java.io.IOException;
import java.util.function.Consumer;

public class VoiceCommandService {

    private final String modelPath;
    private Thread listenerThread;
    private volatile boolean running;
    private Consumer<String> onCommand;
    private volatile boolean paused;

    private TargetDataLine mic;
    private Recognizer recognizer;
    private Model model;

    private static final int NOISE_FLOOR = 80; // was 220
    private static final double TARGET_RMS = 0.08;
    private static final double MIN_GAIN = 0.75;
    private static final double MAX_GAIN = 1.5; // was 3.0

    public VoiceCommandService(String modelPath) {
        this.modelPath = modelPath;
    }

    public void setOnCommand(Consumer<String> callback) {
        this.onCommand = callback;
    }

    private static AudioFormat pickVoiceFormat() {
        int[][] candidates = {
                { 16000, 1, 16 }, { 16000, 2, 16 },
                { 44100, 1, 16 }, { 44100, 2, 16 },
                { 48000, 1, 16 }, { 48000, 2, 16 },
                { 22050, 1, 16 }, { 22050, 2, 16 },
                { 8000, 1, 16 }, { 8000, 2, 16 },
        };
        for (int[] c : candidates) {
            int frameSize = (c[2] / 8) * c[1];
            AudioFormat fmt = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    c[0], c[2], c[1], frameSize, c[0], false);
            try {
                TargetDataLine test = (TargetDataLine) AudioSystem
                        .getLine(new DataLine.Info(TargetDataLine.class, fmt));
                test.open(fmt);
                test.close();
                return fmt;
            } catch (Exception ignored) {
            }
        }
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
            Mixer m = AudioSystem.getMixer(mi);
            for (Line.Info li : m.getTargetLineInfo()) {
                if (li.getLineClass() == TargetDataLine.class) {
                    try {
                        TargetDataLine test = (TargetDataLine) m.getLine(li);
                        test.open();
                        AudioFormat fmt = test.getFormat();
                        test.close();
                        return fmt;
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        throw new IllegalStateException(
                "No supported microphone format found on this system.");
    }

    public void start() throws IOException, LineUnavailableException {
        if (running)
            return;

        model = new Model(modelPath);
        recognizer = new Recognizer(model, 16000);

        AudioFormat chosenFormat = pickVoiceFormat();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, chosenFormat);
        mic = (TargetDataLine) AudioSystem.getLine(info);
        mic.open(chosenFormat);
        mic.start();

        running = true;
        paused = false;
        final float sourceRate = chosenFormat.getSampleRate();
        final int channels = chosenFormat.getChannels();
        final int sampleBytes = chosenFormat.getSampleSizeInBits() / 8;

        System.out.println(">>> Voice listener format: " + chosenFormat);

        listenerThread = new Thread(() -> {
            int chunkBytes = (int) (sourceRate * 0.03f) * sampleBytes * channels;
            if (chunkBytes < 512)
                chunkBytes = 512;
            byte[] buf = new byte[chunkBytes];

            try {
                while (running) {
                    if (paused || mic == null) {
                        Thread.sleep(50);
                        continue;
                    }
                    int n = mic.read(buf, 0, buf.length);
                    if (n <= 0)
                        continue;

                    byte[] cleaned = denoise(buf, n, sampleBytes, channels);

                    byte[] audio16k = (sourceRate == 16000f && channels == 1)
                            ? cleaned
                            : resample(cleaned, cleaned.length, sourceRate, channels, 16000f);

                    if (recognizer.acceptWaveForm(audio16k, audio16k.length)) {
                        String json = recognizer.getResult();
                        String text = extract(json).toLowerCase();
                        if (!text.isBlank()) {
                            handlePhrase(text);
                        }
                    }
                }
            } catch (Exception e) {
                if (running)
                    e.printStackTrace();
            } finally {
                try {
                    if (mic != null) {
                        mic.stop();
                        mic.close();
                    }
                    if (recognizer != null)
                        recognizer.close();
                    if (model != null)
                        model.close();
                } catch (Exception ignored) {
                }
            }
        }, "voice-command-listener");
        listenerThread.setDaemon(true);
        listenerThread.start();
    }

    /** Close the mic so AudioRecorder can use it without contention. */
    public void pause() {
        if (paused)
            return;
        paused = true;
        if (mic != null) {
            try {
                mic.stop();
                mic.close();
            } catch (Exception ignored) {
            }
            mic = null;
        }
    }

    /** Re-open the mic and continue listening. */
    public void resume() {
        if (!paused || !running)
            return;
        paused = false;
        new Thread(() -> {
            try {
                AudioFormat fmt = pickVoiceFormat();
                DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
                mic = (TargetDataLine) AudioSystem.getLine(info);
                mic.open(fmt);
                mic.start();
            } catch (Exception e) {
                System.err.println(">>> resume() failed: " + e.getMessage());
            }
        }, "voice-resume").start();
    }

    private byte[] denoise(byte[] input, int length, int sampleBytes, int channels) {
        int samples = length / sampleBytes;
        byte[] out = new byte[length];
        if (samples == 0)
            return out;

        long sum = 0;
        for (int i = 0; i < samples; i++) {
            int off = i * sampleBytes;
            short s = (short) ((input[off] & 0xFF) | ((sampleBytes >= 2 ? input[off + 1] : 0) << 8));
            sum += (long) s * s;
        }
        double rms = Math.sqrt(sum / (double) samples);

        if (rms < NOISE_FLOOR) {
            return out;
        }

        double targetRmsAbs = TARGET_RMS * 32768.0;
        double gain = targetRmsAbs / rms;
        gain = Math.max(MIN_GAIN, Math.min(MAX_GAIN, gain));

        for (int i = 0; i < samples; i++) {
            int off = i * sampleBytes;
            short s = (short) ((input[off] & 0xFF) | ((sampleBytes >= 2 ? input[off + 1] : 0) << 8));

            int v = (int) (s * gain);
            if (Math.abs(v) < NOISE_FLOOR) {
                v = (int) (v * 0.3); // soft gate
            }
            if (v > 32767)
                v = 32767;
            if (v < -32768)
                v = -32768;

            out[off] = (byte) (v & 0xFF);
            out[off + 1] = (byte) ((v >> 8) & 0xFF);
        }
        return out;
    }

    private byte[] resample(byte[] input, int inputLength,
            float fromRate, int channels, float toRate) {
        int bytesPerSample = 2 * channels;
        int inSamples = inputLength / bytesPerSample;
        int outSamples = (int) (inSamples * toRate / fromRate);
        byte[] output = new byte[outSamples * 2];

        for (int i = 0; i < outSamples; i++) {
            float srcIndex = i * fromRate / toRate;
            int i0 = (int) Math.floor(srcIndex);
            int i1 = Math.min(i0 + 1, inSamples - 1);
            float frac = srcIndex - i0;

            short s0 = readSample(input, i0, channels);
            short s1 = readSample(input, i1, channels);
            short s = (short) (s0 * (1 - frac) + s1 * frac);

            output[i * 2] = (byte) (s & 0xFF);
            output[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        return output;
    }

    private short readSample(byte[] data, int sampleIndex, int channels) {
        if (channels == 1) {
            int offset = sampleIndex * 2;
            return (short) ((data[offset] & 0xFF) | (data[offset + 1] << 8));
        }
        int offset = sampleIndex * 4;
        short left = (short) ((data[offset] & 0xFF) | (data[offset + 1] << 8));
        short right = (short) ((data[offset + 2] & 0xFF) | (data[offset + 3] << 8));
        return (short) ((left + right) / 2);
    }

    private void handlePhrase(String text) {
        if (onCommand == null)
            return;

        String command = null;

        if (containsWord(text, "answer") || containsWord(text, "start")
                || containsWord(text, "record")) {
            command = "answer";
        } else if (containsWord(text, "stop") || containsWord(text, "done")
                || containsWord(text, "end")) {
            command = "stop";
        } else if (containsWord(text, "next") || containsWord(text, "forward")) {
            command = "next";
        } else if (containsWord(text, "skip") || containsWord(text, "pass")) {
            command = "skip";
        } else if (containsWord(text, "previous") || containsWord(text, "back")) {
            command = "previous";
        } else if (containsWord(text, "repeat") || containsWord(text, "again")
                || containsWord(text, "read")) {
            command = "repeat";
        } else if (containsWord(text, "hear") || containsWord(text, "play")) {
            command = "hear";
        } else if (containsWord(text, "slower") || containsWord(text, "slow")) {
            command = "slower";
        } else if (containsWord(text, "faster") || containsWord(text, "fast")) {
            command = "faster";
        } else if (containsWord(text, "normal") || containsWord(text, "reset")) {
            command = "normal";
        } else if (containsWord(text, "submit") || containsWord(text, "send")
                || containsWord(text, "finish")) {
            command = "submit";
        } else if (containsWord(text, "help") || containsWord(text, "commands")) {
            command = "help";
        } else if (containsWord(text, "voice") || containsWord(text, "button")) {
            command = "toggle";
        } else if (containsWord(text, "yes") || containsWord(text, "confirm")) {
            command = "yes";
        } else if (containsWord(text, "no") || containsWord(text, "cancel")) {
            command = "no";
        }

        if (command != null) {
            System.out.println(">>> Voice command: " + command);
            onCommand.accept(command);
        }
    }

    private boolean containsWord(String text, String word) {
        return (" " + text + " ").contains(" " + word + " ");
    }

    private String extract(String json) {
        int start = json.indexOf("\"text\" : \"") + 10;
        int end = json.indexOf("\"", start);
        return (start > 9 && end > start) ? json.substring(start, end) : "";
    }

    public void stop() {
        running = false;
        if (listenerThread != null) {
            try {
                listenerThread.join(500);
            } catch (InterruptedException ignored) {
            }
        }
    }
}