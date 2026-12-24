# The external Function mh.bedrock-converse-1.0 (env python-3): one Amazon Bedrock Converse call - the input Variables
# model, region and prompt; the model's text goes into the output Variable answer.
#
# The Processor runs it as  <env python-3> bedrock_converse.py <path of the task's params-v2.yaml>
# (mh.task-params-version: 2). An input Variable's file is <task.workingPath>/<its dataType>/<its id>, an output
# Variable's file is <task.workingPath>/artifacts/<its id>. Standard library only - the params are read line by line,
# not with PyYAML.
#
# The call is authenticated with an Amazon Bedrock API key sent as a bearer token (Authorization: Bearer <key>). The key
# is the Function's api.keyCode AWS_BEARER_TOKEN_BEDROCK, handed over by the Processor through its loopback secret
# channel - the protocol of MH's Java client ai.metaheuristic.commons.function.sdk.MhSecretClient: connect to
# 127.0.0.1:task.secretPort, send [4-byte big-endian length][task.checkCode as UTF-8], read [4-byte big-endian
# length][key], close. No boto3: AWS's boto3 sample takes the key from the environment variable
# AWS_BEARER_TOKEN_BEDROCK, and a Vault key never goes into the environment. The key is never printed, and the request
# never follows a redirect, so the key goes to the Bedrock endpoint only.
#
# A short-term Bedrock API key carries one Region in its credential scope - the input region must be that Region.
# Converse: POST https://bedrock-runtime.<region>.amazonaws.com/model/<model id>/converse. An HTTP error (403 "... is not
# available for this account", 429 "Too many tokens per day", ...) fails the Task with the status and Bedrock's message
# on the console.

import json
import os
import re
import socket
import struct
import sys
import urllib.error
import urllib.parse
import urllib.request

TASK_KEY = re.compile(r'^  [A-Za-z]')

MODEL = 'model'
REGION = 'region'
PROMPT = 'prompt'
ANSWER = 'answer'

# {region} is filled in; a test points it at a local server
ENDPOINT = 'https://bedrock-runtime.{region}.amazonaws.com'
MAX_TOKENS = 512
HTTP_TIMEOUT = 120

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


def section_items(params_text, section):
    """The maps listed under task.<section> (inputs or outputs) - each as a dict of its scalar keys."""
    items = []
    inside = False
    for line in params_text.splitlines():
        if line.startswith('  ' + section + ':'):
            inside = True
            continue
        if not inside:
            continue
        if TASK_KEY.match(line):
            break
        if line.startswith('  - '):
            items.append({})
            line = '    ' + line[4:]
        if items and line.startswith('    ') and ':' in line:
            k, v = line.strip().split(':', 1)
            items[-1][k.strip()] = v.strip().strip("'\"")
    return items


def by_name(items, name, section):
    for item in items:
        if item.get('name') == name:
            return item
    raise ValueError("no " + section + " Variable " + name + " in the task params, declared: "
                     + str([i.get('name') for i in items]))


def read_input(working_path, inputs, name):
    var = by_name(inputs, name, 'input')
    if var.get('empty') == 'true':
        raise ValueError("the input Variable " + name + " is empty")
    with open(os.path.join(working_path, var.get('dataType') or 'variable', var['id']), 'r', encoding='utf-8') as f:
        return f.read().strip()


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


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """A redirect is refused, not followed - the bearer key must not go to any other address."""
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise urllib.error.HTTPError(req.full_url, code, 'redirect refused: ' + str(newurl), headers, fp)


def converse(endpoint, model, prompt, api_key, max_tokens=MAX_TOKENS, timeout=HTTP_TIMEOUT):
    """One Converse call; the parsed response. An HTTP error comes out as urllib.error.HTTPError."""
    url = endpoint + '/model/' + urllib.parse.quote(model, safe='') + '/converse'
    body = json.dumps({'messages': [{'role': 'user', 'content': [{'text': prompt}]}],
                       'inferenceConfig': {'maxTokens': max_tokens}}).encode('utf-8')
    request = urllib.request.Request(url, data=body, method='POST', headers={
        'Content-Type': 'application/json', 'Accept': 'application/json', 'Authorization': 'Bearer ' + api_key})
    with urllib.request.build_opener(_NoRedirect).open(request, timeout=timeout) as response:
        return json.loads(response.read().decode('utf-8'))


def answer_text(response):
    """The text blocks of the model's message, joined."""
    content = ((response.get('output') or {}).get('message') or {}).get('content') or []
    return ''.join(block.get('text', '') for block in content if isinstance(block, dict))


def main(params_path):
    with open(params_path, 'r', encoding='utf-8') as f:
        params_text = f.read()
    working_path = task_value(params_text, 'workingPath')
    inputs = section_items(params_text, 'inputs')
    model = read_input(working_path, inputs, MODEL)
    region = read_input(working_path, inputs, REGION)
    prompt = read_input(working_path, inputs, PROMPT)
    answer_file = os.path.join(working_path, 'artifacts', by_name(section_items(params_text, 'outputs'), ANSWER, 'output')['id'])
    endpoint = ENDPOINT.format(region=region)
    print('Bedrock Converse: model ' + model + ', endpoint ' + endpoint + ', prompt ' + str(len(prompt)) + ' chars'
          + ' (python ' + sys.version.split()[0] + ')')

    key = read_secret(params_text)
    try:
        print('AWS_BEARER_TOKEN_BEDROCK received from the Processor (' + str(len(key)) + ' bytes)')
        response = converse(endpoint, model, prompt, key.decode('utf-8'))
    except urllib.error.HTTPError as e:
        detail = ''
        try:
            detail = e.read().decode('utf-8', errors='replace')[:2000]
        except Exception:
            pass
        error_type = e.headers.get('x-amzn-ErrorType') if e.headers is not None else None
        print('FAILED: HTTP ' + str(e.code) + (' ' + error_type if error_type else '') + ' ' + (detail or str(e.reason)))
        return 1
    finally:
        zero(key)

    text = answer_text(response)
    usage = response.get('usage') or {}
    print('stopReason ' + str(response.get('stopReason')) + ', inputTokens ' + str(usage.get('inputTokens'))
          + ', outputTokens ' + str(usage.get('outputTokens')))
    if not text:
        print('FAILED: no text in the response: ' + json.dumps(response)[:2000])
        return 1
    os.makedirs(os.path.dirname(answer_file), exist_ok=True)
    with open(answer_file, 'w', encoding='utf-8') as f:
        f.write(text)
    print('answer: ' + str(len(text)) + ' chars -> ' + answer_file)
    return 0


if __name__ == '__main__':
    if len(sys.argv) < 2:
        print('usage: bedrock_converse.py <params-v2.yaml>', file=sys.stderr)
        sys.exit(2)
    sys.exit(main(sys.argv[1]))
