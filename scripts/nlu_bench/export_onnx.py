"""
Экспорт модели эмбеддингов в ONNX для Android.

Модель на выходе сразу отдаёт нормализованный вектор предложения [1, dim]
(пулинг CLS + L2 встроены в граф) — на Kotlin остаётся только скалярное произведение.

    python export_onnx.py                       # cointegrated/rubert-tiny2 -> ../../app/src/main/assets/nlu/
    python export_onnx.py --check               # + сравнение с sentence-transformers
"""
import argparse
import shutil
from pathlib import Path

import numpy as np
import torch
from transformers import AutoModel, AutoTokenizer

HERE = Path(__file__).parent
OUT_DIR = HERE.parent.parent / "app" / "src" / "main" / "assets" / "nlu"


class SentenceEncoder(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, input_ids, attention_mask, token_type_ids):
        hidden = self.model(input_ids=input_ids, attention_mask=attention_mask,
                            token_type_ids=token_type_ids).last_hidden_state
        cls = hidden[:, 0]
        return torch.nn.functional.normalize(cls, p=2, dim=1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", default="cointegrated/rubert-tiny2")
    ap.add_argument("--out", default=str(OUT_DIR))
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    fp32_path = out / "encoder_fp32.onnx"
    int8_path = out / "encoder.onnx"

    tokenizer = AutoTokenizer.from_pretrained(args.model)
    model = AutoModel.from_pretrained(args.model).eval()
    encoder = SentenceEncoder(model)

    sample = tokenizer(["открой окно водителя"], return_tensors="pt")
    torch.onnx.export(encoder,
                      (sample["input_ids"], sample["attention_mask"], sample["token_type_ids"]),
                      str(fp32_path),
                      input_names=["input_ids", "attention_mask", "token_type_ids"],
                      output_names=["sentence_embedding"],
                      dynamic_axes={"input_ids": {0: "batch", 1: "seq"},
                                    "attention_mask": {0: "batch", 1: "seq"},
                                    "token_type_ids": {0: "batch", 1: "seq"},
                                    "sentence_embedding": {0: "batch"}},
                      opset_version=17,
                      dynamo=False)

    from onnxruntime.quantization import QuantType, quantize_dynamic
    quantize_dynamic(str(fp32_path), str(int8_path), weight_type=QuantType.QInt8)
    fp32_path.unlink()

    # tokenizer.json для DJL HuggingFaceTokenizer
    tokenizer_src = Path(tokenizer.name_or_path)
    tokenizer.save_pretrained(out / "_tok")
    shutil.copy(out / "_tok" / "tokenizer.json", out / "tokenizer.json")
    shutil.rmtree(out / "_tok")

    print(f"saved {int8_path} ({int8_path.stat().st_size / 1e6:.1f} MB), tokenizer.json")

    if args.check:
        import onnxruntime as ort
        from sentence_transformers import SentenceTransformer
        st = SentenceTransformer(args.model)
        sess = ort.InferenceSession(str(int8_path))
        texts = ["открой окно водителя", "мне холодно", "включи подогрев сиденья и руля"]
        ref = st.encode(texts, normalize_embeddings=True)
        for t, r in zip(texts, ref):
            enc = tokenizer([t], return_tensors="np")
            got = sess.run(None, {k: enc[k].astype(np.int64) for k in
                                  ("input_ids", "attention_mask", "token_type_ids")})[0][0]
            print(f"  cos(st, onnx-int8) = {float(np.dot(r, got)):.4f}  '{t}'")


if __name__ == "__main__":
    main()
