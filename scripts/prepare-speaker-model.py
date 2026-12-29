"""Convert the pinned WeSpeaker ResNet34-LM export to a fixed-size LiteRT model.

Use Python 3.12 with tensorflow-cpu==2.19.1 numpy==2.1.3 onnx==1.17.0
and onnxruntime==1.22.1. Pass the ONNX file listed in voice-time/NOTICE.txt.
"""
import hashlib
from pathlib import Path
import sys

import numpy as np
import onnx
import onnxruntime
import tensorflow as tf

source = Path(sys.argv[1]).read_bytes()
assert hashlib.sha256(source).hexdigest() == "ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b"
graph = onnx.load_from_string(source).graph
weights = {v.name: onnx.numpy_helper.to_array(v) for v in graph.initializer}


def features(pcm):
    # Kaldi log-mel filterbanks, 25 ms Hamming frames at 10 ms intervals.
    frames = tf.gather(pcm, np.arange(64)[:, None] * 160 + np.arange(400), axis=1)[0]
    frames -= tf.reduce_mean(frames, axis=1, keepdims=True)
    frames -= 0.97 * tf.concat([frames[:, :1], frames[:, :-1]], axis=1)
    windowed = frames * np.hamming(400).astype(np.float32)
    # Real and imaginary DFT matrices keep the graph on built-in float operators.
    basis = np.fft.rfft(np.eye(400), n=512)
    power = (windowed @ basis.real.astype(np.float32)) ** 2 + (windowed @ basis.imag.astype(np.float32)) ** 2
    edges = np.linspace(np.log1p(20 / 700), np.log1p(8000 / 700), 82)
    frequencies = np.log1p(np.fft.rfftfreq(512, 1 / 16000)[:, None] / 700)
    filters = np.maximum(0, 1 - abs(frequencies - edges[1:-1]) / (edges[1] - edges[0]))
    mel = tf.math.log(tf.maximum(power @ filters.astype(np.float32), 1.1920929e-7))
    return (mel - tf.reduce_mean(mel, axis=0, keepdims=True))[None, :, :]


@tf.function(input_signature=[tf.TensorSpec([1, 10480], tf.float32)])
def embed(pcm):
    # Translate the pinned NCHW graph to NHWC for mobile convolution kernels.
    values = {"222": tf.transpose(features(pcm), [0, 2, 1])[:, :, :, None]}
    for node in graph.node[3:]:
        if node.op_type == "ReduceMean":
            break
        x = values[node.input[0]]
        if node.op_type == "Conv":
            kernel, bias = [weights[key] for key in node.input[1:]]
            attrs = {a.name: a.ints for a in node.attribute}
            p = attrs["pads"][0]
            x = tf.pad(x, [[0, 0], [p, p], [p, p], [0, 0]])
            x = tf.nn.conv2d(x, kernel.transpose(2, 3, 1, 0), attrs["strides"][0], "VALID") + bias
        elif node.op_type == "Relu":
            x = tf.nn.relu(x)
        elif node.op_type == "Add":
            x = x + values[node.input[1]]
        else:
            raise ValueError(node.op_type)
        values[node.output[0]] = x

    # Temporal statistics pooling, with sample standard deviation.
    mean = tf.reduce_mean(x, axis=2, keepdims=True)
    std = tf.sqrt(tf.reduce_sum((x - mean) ** 2, axis=2, keepdims=True) / (x.shape[2] - 1) + 1e-8)
    pooled = tf.concat([tf.reshape(tf.transpose(t, [0, 3, 1, 2]), [1, -1]) for t in (mean, std)], axis=1)
    result = pooled @ weights["model.seg_1.weight"].T + weights["model.seg_1.bias"]
    return tf.math.l2_normalize(result - weights["mean_vec"], axis=1)


converter = tf.lite.TFLiteConverter.from_concrete_functions([embed.get_concrete_function()], embed)
converter.optimizations = [tf.lite.Optimize.DEFAULT]
converter.target_spec.supported_types = [tf.float16]
model = converter.convert()
lite = tf.lite.Interpreter(model_content=model)
lite.allocate_tensors()
original = onnxruntime.InferenceSession(source)
for signal in np.random.default_rng(42).normal(0, 1000, (3, 1, 10480)).astype(np.float32):
    reference = original.run(None, {"feats": features(signal).numpy()})[0]
    lite.set_tensor(lite.get_input_details()[0]["index"], signal)
    lite.invoke()
    actual = lite.get_tensor(lite.get_output_details()[0]["index"])
    assert np.sum(actual * reference) / np.linalg.norm(reference) > 0.999
output = Path(__file__).resolve().parents[1] / "app/src/main/assets/voice-time/speaker.tflite"
output.write_bytes(model)
print(hashlib.sha256(model).hexdigest(), output)
