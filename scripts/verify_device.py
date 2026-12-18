"""Hardware protocol check: briefly light each GPIO, then leave every LED off."""
import sys
import time
import serial

PINS = [23, 22, 21, 19, 18, 17, 16, 4, 32, 33, 25, 26, 27, 14, 13]
port = sys.argv[1] if len(sys.argv) > 1 else '/dev/cu.usbserial-0001'
with serial.Serial(port, 115200, timeout=2) as device:
    time.sleep(4)
    device.reset_input_buffer()

    def command(text):
        device.write((text + '\n').encode())
        deadline = time.monotonic() + 4
        while time.monotonic() < deadline:
            line = device.readline().decode(errors='replace').strip()
            if line.startswith(('STATE ', 'ERR ')):
                return line
        raise AssertionError('No response to ' + text)

    try:
        assert command('ALL 0') == 'STATE 0'
        for index, pin in enumerate(PINS):
            assert command(f'SET {pin} 1') == f'STATE {1 << index}'
            assert command('GET') == f'STATE {1 << index}'
            time.sleep(0.12)
            assert command(f'SET {pin} 0') == 'STATE 0'
            print(f'PASS GPIO {pin}: ON / GET / OFF')
        for invalid in ['SET 34 1', 'SET 0 1', 'SET 23 2', 'SET 23 1 extra', 'BOGUS']:
            assert command(invalid).startswith('ERR ')
            assert command('GET') == 'STATE 0'
        device.write(b'SET 23 ')
        time.sleep(0.03)
        device.write(b'1\r\n')
        assert device.readline().decode().strip() == 'STATE 1'
        print('PASS invalid commands and fragmented CRLF command')
    finally:
        assert command('ALL 0') == 'STATE 0'
        print('FINAL: all 15 GPIO outputs OFF')
