"""Minimal pure-Python reader for .dex files.

Shared by dex_guard.py and check_manifest_dex.py. Reads only the
string table and the per-method code headers (registers_size). No
third-party packages are needed.
"""

import struct
import zipfile


def _uleb128(data, offset):
    result = 0
    shift = 0
    while True:
        byte = data[offset]
        offset += 1
        result |= (byte & 0x7F) << shift
        if (byte & 0x80) == 0:
            break
        shift += 7
    return result, offset


def _read_string(data, offset):
    _utf16_size, offset = _uleb128(data, offset)
    end = data.index(b"\x00", offset)
    raw = data[offset:end]
    return raw.decode("utf-8", errors="replace")


class DexFile:
    def __init__(self, data):
        if len(data) < 112 or data[:3] != b"dex":
            raise ValueError("not a dex file")
        header = struct.unpack_from("<8sI20s20I", data, 0)
        # header layout after magic/checksum/signature:
        # file_size, header_size, endian, link_size, link_off, map_off,
        # string_ids_size, string_ids_off, type_ids_size, type_ids_off,
        # proto_ids_size, proto_ids_off, field_ids_size, field_ids_off,
        # method_ids_size, method_ids_off, class_defs_size, class_defs_off,
        # data_size, data_off
        values = header[3:]
        (
            self.file_size,
            self.header_size,
            _endian,
            _link_size,
            _link_off,
            _map_off,
            self.string_ids_size,
            self.string_ids_off,
            self.type_ids_size,
            self.type_ids_off,
            _proto_ids_size,
            _proto_ids_off,
            _field_ids_size,
            _field_ids_off,
            self.method_ids_size,
            self.method_ids_off,
            self.class_defs_size,
            self.class_defs_off,
            _data_size,
            _data_off,
        ) = values
        self.data = data
        self.strings = self._read_strings()
        self.types = self._read_types()
        self.methods = self._read_methods()

    def _read_strings(self):
        out = []
        for i in range(self.string_ids_size):
            (string_off,) = struct.unpack_from("<I", self.data, self.string_ids_off + 4 * i)
            out.append(_read_string(self.data, string_off))
        return out

    def _read_types(self):
        out = []
        for i in range(self.type_ids_size):
            (string_idx,) = struct.unpack_from("<I", self.data, self.type_ids_off + 4 * i)
            out.append(self.strings[string_idx])
        return out

    def _read_methods(self):
        out = []
        for i in range(self.method_ids_size):
            class_idx, proto_idx, name_idx = struct.unpack_from(
                "<HHI", self.data, self.method_ids_off + 8 * i
            )
            out.append((class_idx, proto_idx, self.strings[name_idx]))
        return out

    def method_registers(self):
        """Yield (class descriptor, method name, registers_size) per method
        that has a code item."""
        for i in range(self.class_defs_size):
            base = self.class_defs_off + 32 * i
            (class_idx, _access, _super, _ifaces, _src, _ann, class_data_off, _static) = (
                struct.unpack_from("<8I", self.data, base)
            )
            if class_data_off == 0:
                continue
            class_desc = self.types[class_idx]
            offset = class_data_off
            static_fields, offset = _uleb128(self.data, offset)
            instance_fields, offset = _uleb128(self.data, offset)
            direct_methods, offset = _uleb128(self.data, offset)
            virtual_methods, offset = _uleb128(self.data, offset)
            for _ in range(static_fields + instance_fields):
                _diff, offset = _uleb128(self.data, offset)
                _flags, offset = _uleb128(self.data, offset)
            method_idx = 0
            for _ in range(direct_methods):
                method_idx, offset, code_off = self._read_method_entry(offset, method_idx)
                yield from self._method_registers(class_desc, method_idx, code_off)
            method_idx = 0
            for _ in range(virtual_methods):
                method_idx, offset, code_off = self._read_method_entry(offset, method_idx)
                yield from self._method_registers(class_desc, method_idx, code_off)

    def _read_method_entry(self, offset, method_idx):
        diff, offset = _uleb128(self.data, offset)
        _flags, offset = _uleb128(self.data, offset)
        code_off, offset = _uleb128(self.data, offset)
        return method_idx + diff, offset, code_off

    def _method_registers(self, class_desc, method_idx, code_off):
        if code_off == 0 or method_idx >= len(self.methods):
            return
        (registers_size,) = struct.unpack_from("<H", self.data, code_off)
        _class_idx, _proto_idx, name = self.methods[method_idx]
        yield (class_desc, name, registers_size)


def dex_files_in_apk(apk_path):
    """Yield DexFile objects for every classes*.dex entry in the APK."""
    out = []
    with zipfile.ZipFile(apk_path) as archive:
        for name in archive.namelist():
            base = name.rsplit("/", 1)[-1]
            if base == "classes.dex" or (
                base.startswith("classes") and base.endswith(".dex")
            ):
                out.append(DexFile(archive.read(name)))
    if not out:
        raise ValueError("no classes.dex found in %s" % apk_path)
    return out
