"""Negative checks for the translation harness, not game implementation mirrors."""
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'tools/portlab'))
from lift import compile_function, private_output, routine
from run import compare


class HarnessGuards(unittest.TestCase):
    def test_public_output_rejected(self):
        with self.assertRaisesRegex(ValueError,'ignored'):
            private_output(ROOT/'tools/portlab/leaked.dll')

    def test_traversal_rejected(self):
        with self.assertRaisesRegex(ValueError,'ignored'):
            private_output(ROOT/'build/../tools/leaked.ll')

    def test_wrong_library_rejected(self):
        with self.assertRaisesRegex(ValueError,'SHA-256'):
            routine(Path(__file__),'not-a-symbol')

    def test_register_difference_detected(self):
        self.assertTrue(compare({'R4':1},{'R4':2},b'aa',b'aa')[0])

    def test_memory_and_length_difference_detected(self):
        self.assertEqual(compare({}, {}, b'ab', b'ac')[1],1)
        self.assertEqual(compare({}, {}, b'ab', b'a')[1],1)

    def test_conditional_calls_rejected(self):
        # Authored ARM BLNE and SVCNE fixtures; no original game bytes here.
        for instruction in (bytes.fromhex('0000001b'),bytes.fromhex('0000001f')):
            with self.subTest(instruction=instruction.hex()):
                with patch('lift.routine',return_value=(0x1000,instruction+bytes.fromhex('1eff2fe1'))):
                    with self.assertRaisesRegex(ValueError,'calls/syscalls'):
                        compile_function(Path('unused'),'synthetic',ROOT/'build/portlab-guards',Path('unused'))


if __name__=='__main__': unittest.main()
