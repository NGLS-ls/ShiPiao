"""Rebuild the bundled PP-OCRv5 REC from the original asset.

python -m pip install onnx==1.24.0 onnxruntime numpy
python tools/compact_rec.py original.onnx app/src/main/assets/ppocrv5/ch_PP-OCRv5_rec_mobile.onnx
The original asset is available at commit 97129d3 under the same path.
"""
import argparse
import hashlib
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper
import onnxruntime as ort


def compact(source):
    if hashlib.sha256(source).hexdigest() != "5825fc7ebf84ae7a412be049820b4d86d77620f204a041697b0494669b1742c5":
        raise ValueError("Expected the original PP-OCRv5 mobile REC asset")
    model = onnx.load_from_string(source)
    graph = model.graph
    # Keep Softmax and all original weights. TopK breaks ties by lower index,
    # matching the old strict-greater scan, including CTC blank at index 0.
    logits = graph.output.pop()
    dims = [d.dim_param for d in logits.type.tensor_type.shape.dim[:2]] + [1]
    graph.initializer.append(helper.make_tensor("ctc_k", TensorProto.INT64, [1], [1]))
    graph.node.append(helper.make_node("TopK", [logits.name, "ctc_k"],
                                       ["ctc_scores", "ctc_indices"], axis=2))
    graph.output.extend([helper.make_tensor_value_info("ctc_scores", TensorProto.FLOAT, dims),
                         helper.make_tensor_value_info("ctc_indices", TensorProto.INT64, dims)])
    onnx.checker.check_model(model)
    return model.SerializeToString()


def verify(source, result):
    old, new = [ort.InferenceSession(m, providers=["CPUExecutionProvider"]) for m in (source, result)]
    assert old.get_modelmeta().custom_metadata_map == new.get_modelmeta().custom_metadata_map
    rng = np.random.default_rng(42)
    for batch, width in [(1, 16), (1, 32), (8, 131), (4, 300), (1, 1024)]:
        image = rng.uniform(-1, 1, (batch, 3, 48, width)).astype("float32")
        inputs = {old.get_inputs()[0].name: image}
        full, = old.run(None, inputs)
        scores, indices = new.run(None, inputs)
        np.testing.assert_array_equal(indices[..., 0], full.argmax(axis=2))
        np.testing.assert_array_equal(scores[..., 0], full.max(axis=2))
        print(f"{batch} x {width} OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("dest", type=Path)
    args = parser.parse_args()
    original = args.source.read_bytes()
    packed = compact(original)
    verify(original, packed)
    args.dest.write_bytes(packed)
    print(len(packed), hashlib.sha256(packed).hexdigest())
