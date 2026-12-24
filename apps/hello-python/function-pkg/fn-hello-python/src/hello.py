# The external Function mh.hello-python-1.1 (env python-3): writes "Hello, world at <date/time>" into the output Variable
# greeting and the value of the Vault key TEST_KEY into the output Variable testKey.
#
# The Processor runs it as  <env python-3> hello.py <path of the task's params-v2.yaml>  (mh.task-params-version: 2).
# An output Variable's file is <task.workingPath>/artifacts/<the Variable's id>; both come from the params. Standard
# library only - the params are read line by line, not with PyYAML, which a plain python3.13 doesn't have.
#
# TEST_KEY is the Function's api.keyCode (mh-function.yaml). The Processor hands it over through its loopback secret
# channel - the protocol of MH's Java client ai.metaheuristic.commons.function.sdk.MhSecretClient: connect to
# 127.0.0.1:task.secretPort, send [4-byte big-endian length][task.checkCode as UTF-8], read [4-byte big-endian
# length][key], close. The key is never printed; it is written only into testKey, which is what this test flow checks.

import os
import re
import socket
import struct
import sys
from datetime import datetime

TASK_KEY = re.compile(r'^  [A-Za-z]')

GREETING = 'greeting'
TEST_KEY = 'testKey'

# Hard cap on the key frame the Processor may send - the same as MhSecretClient.MAX_KEY_FRAME_BYTES.
MAX_KEY_FRAME_BYTES = 65_536
# Connect / read timeout of the loopback handshake, in seconds - MhSecretClient.DEFAULT_CONNECT_TIMEOUT_MS.
CONNECT_TIMEOUT = 5.0


def task_value(params_text, key):
    """The value of a scalar key directly under 'task:', e.g. workingPath."""
    prefix = '  ' + key + ':'
    for line in params_text.splitlines():
        if line.startswith(prefix):
            return line[len(prefix):].strip().strip("'\"")
    raise ValueError("no task." + key + " in the task params")


def output_ids(params_text):
    """name -> id of every Variable listed under task.outputs."""
    items = []
    in_outputs = False
    for line in params_text.splitlines():
        if line.startswith('  outputs:'):
            in_outputs = True
            continue
        if not in_outputs:
            continue
        if TASK_KEY.match(line):
            break
        if line.startswith('  - '):
            items.append({})
            line = '    ' + line[4:]
        if items and line.startswith('    ') and ':' in line:
            k, v = line.strip().split(':', 1)
            items[-1][k.strip()] = v.strip().strip("'\"")
    return {i['name']: i['id'] for i in items if 'name' in i and 'id' in i}


def output_file(working_path, ids, name):
    if name not in ids:
        raise ValueError("no output Variable " + name + " in the task params, outputs: " + str(sorted(ids)))
    return os.path.join(working_path, 'artifacts', ids[name])


def read_exactly(sock, n):
    """Exactly n bytes from sock, as a bytearray. A close before that means the Processor refused the check-code."""
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise IOError('unexpected EOF reading a frame of the secret channel')
        buf.extend(chunk)
    return buf


def read_secret(params_text):
    """The key the Processor provisioned for this task, as a bytearray - mutable, so it can be zeroed."""
    port = int(task_value(params_text, 'secretPort'))
    check_code = task_value(params_text, 'checkCode').encode('utf-8')
    with socket.create_connection(('127.0.0.1', port), timeout=CONNECT_TIMEOUT) as sock:
        sock.settimeout(CONNECT_TIMEOUT)
        sock.sendall(struct.pack('>I', len(check_code)))
        sock.sendall(check_code)
        length = struct.unpack('>I', read_exactly(sock, 4))[0]
        if length > MAX_KEY_FRAME_BYTES:
            raise IOError('invalid key frame length: ' + str(length))
        return read_exactly(sock, length)


def zero(buf):
    for i in range(len(buf)):
        buf[i] = 0


def main(params_path):
    with open(params_path, 'r', encoding='utf-8') as f:
        params_text = f.read()
    working_path = task_value(params_text, 'workingPath')
    ids = output_ids(params_text)

    greeting_file = output_file(working_path, ids, GREETING)
    greeting = "Hello, world at " + datetime.now().astimezone().isoformat(timespec='seconds')
    os.makedirs(os.path.dirname(greeting_file), exist_ok=True)
    with open(greeting_file, 'w', encoding='utf-8') as f:
        f.write(greeting)
    print(greeting + " -> " + greeting_file + " (python " + sys.version.split()[0] + ")")

    key_file = output_file(working_path, ids, TEST_KEY)
    key = read_secret(params_text)
    try:
        with open(key_file, 'wb') as f:
            f.write(key)
        print("TEST_KEY: " + str(len(key)) + " bytes -> " + key_file)
    finally:
        zero(key)
    return 0


if __name__ == '__main__':
    if len(sys.argv) < 2:
        print("usage: hello.py <params-v2.yaml>", file=sys.stderr)
        sys.exit(2)
    sys.exit(main(sys.argv[1]))
