#!/usr/bin/env python3
"""零外部依赖（仅用 Python 标准库）读取 .gguf 文件的四段布局：
① Header（魔数/版本/张量数/KV数）
② Metadata KV（结构、词表、对齐等核心键）
③ Tensor Directory（形状、量化类型、相对数据区字节偏移）
④ Data Section 起点（按 alignment 对齐后的物理偏移）
"""

import struct
import sys

GGML_TYPES = {
    0: "F32", 1: "F16", 2: "Q4_0", 3: "Q4_1", 6: "Q5_0", 7: "Q5_1",
    8: "Q8_0", 9: "Q8_1", 10: "Q2_K", 11: "Q3_K", 12: "Q4_K",
    13: "Q5_K", 14: "Q6_K", 15: "Q8_K", 30: "BF16",
}

SCALAR_FMTS = {
    0: "<B", 1: "<b", 2: "<H", 3: "<h", 4: "<I", 5: "<i",
    6: "<f", 7: "<?", 10: "<Q", 11: "<q", 12: "<d",
}


def read_str(f):
    (n,) = struct.unpack("<Q", f.read(8))
    return f.read(n).decode("utf-8", errors="replace")


def read_val(f, vtype):
    if vtype in SCALAR_FMTS:
        fmt = SCALAR_FMTS[vtype]
        return struct.unpack(fmt, f.read(struct.calcsize(fmt)))[0]
    if vtype == 8:
        return read_str(f)
    if vtype == 9:
        elem_type, count = struct.unpack("<IQ", f.read(12))
        if elem_type in SCALAR_FMTS:
            f.seek(struct.calcsize(SCALAR_FMTS[elem_type]) * count, 1)
        else:
            for _ in range(count):
                read_val(f, elem_type)
        return f"<array[{count}] type={elem_type}>"
    raise ValueError(f"Unsupported GGUF value type: {vtype}")


def main():
    if len(sys.argv) < 2:
        print(f"用法: python3 {sys.argv[0]} <model.gguf> [显示张量条数，默认12]")
        sys.exit(1)

    path = sys.argv[1]
    limit = int(sys.argv[2]) if len(sys.argv) > 2 else 12

    with open(path, "rb") as f:
        f.seek(0, 2)
        file_size = f.tell()
        f.seek(0)

        magic = f.read(4)
        version, n_tensors, n_kv = struct.unpack("<IQQ", f.read(20))
        print(f"=== ① 文件头 (Header) ===")
        print(f"  magic       = {magic!r}  (应为 b'GGUF')")
        print(f"  version     = {version}")
        print(f"  n_tensors   = {n_tensors}")
        print(f"  n_kv        = {n_kv}")
        print(f"  file_size   = {file_size:,} B ({file_size / (1024**2):.2f} MiB)")

        meta = {}
        print(f"\n=== ② 元数据区 (Metadata KV，共 {n_kv} 项) ===")
        for idx in range(n_kv):
            key = read_str(f)
            (vtype,) = struct.unpack("<I", f.read(4))
            val = read_val(f, vtype)
            meta[key] = val
            if not key.startswith("tokenizer.") or key in (
                "tokenizer.ggml.model",
                "tokenizer.ggml.tokens",
                "tokenizer.ggml.eos_token_id",
            ):
                s = repr(val)
                if len(s) > 72:
                    s = s[:69] + "..."
                print(f"  [{idx:2d}] {key:40s} = {s}")

        tensors = []
        for _ in range(n_tensors):
            name = read_str(f)
            (n_dims,) = struct.unpack("<I", f.read(4))
            dims = struct.unpack(f"<{n_dims}Q", f.read(8 * n_dims))
            ggml_type, offset = struct.unpack("<IQ", f.read(12))
            tensors.append((name, dims, ggml_type, offset))

        dir_end = f.tell()
        alignment = int(meta.get("general.alignment", 32))
        data_start = ((dir_end + alignment - 1) // alignment) * alignment
        padding = data_start - dir_end

        print(f"\n=== ③→④ 对齐与数据区起点 ===")
        print(f"  目录结束偏移   = {dir_end:,} B ({dir_end / (1024**2):.2f} MiB)")
        print(f"  alignment      = {alignment} B (补零 {padding} B)")
        print(f"  数据区起点偏移 = {data_start:,} B (占文件前 {data_start / file_size * 100:.2f}%，其余 {100 - data_start / file_size * 100:.2f}% 全是权重数据)")

        print(f"\n=== ③ 张量目录样例（前 {limit} 项，含 blk.0 核心权重）===")
        shown = 0
        for name, dims, tcode, off in tensors:
            if shown < limit or name in ("blk.0.attn_k.weight", "blk.0.attn_v.weight", "blk.0.attn_q.weight"):
                tname = GGML_TYPES.get(tcode, f"type_{tcode}")
                abs_off = data_start + off
                print(f"  {name:30s} shape={str(dims):16s} type={tname:5s} data_off={off:>12,} B  file_off={abs_off:>12,} B")
                shown += 1
            if shown >= limit + 3 and name.startswith("blk.1."):
                break


if __name__ == "__main__":
    main()
