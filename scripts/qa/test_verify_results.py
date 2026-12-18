import tempfile
import unittest
from pathlib import Path
from xml.etree.ElementTree import ParseError
from verify_results import verify


class VerifyResults(unittest.TestCase):
    def setUp(self):
        td = tempfile.TemporaryDirectory()
        self.addCleanup(td.cleanup)
        self.dir = Path(td.name)
        self.dir.joinpath('device').mkdir()
        self.file = self.dir / 'device' / 'TEST-examples.xml'
        self.ok = '<testsuite failures="0"><testcase classname="A" name="one"/><testcase classname="B" name="two"/></testsuite>'

    def test_real_cases_nested_directory(self):
        self.file.write_text(self.ok)
        self.assertEqual(verify(self.dir, {'A', 'B'}), (2, 2))

    def test_no_tests_or_reports(self):
        with self.assertRaises(ValueError):
            verify(self.dir, set())
        self.file.write_text('<testsuite tests="20"/>')
        with self.assertRaises(ValueError):
            verify(self.dir, set())

    def test_missing_required_class(self):
        self.file.write_text(self.ok)
        with self.assertRaises(ValueError):
            verify(self.dir, {'A', 'B', 'C'})

    def test_suite_failures(self):
        for field in ('failures', 'errors', 'skipped', 'disabled'):
            self.file.write_text(self.ok.replace('failures="0"', field+'="1"'))
            with self.subTest(field=field), self.assertRaises(ValueError):
                verify(self.dir, {'A'})

    def test_case_outcomes(self):
        for field in ('failure', 'error', 'skipped'):
            self.file.write_text(self.ok.replace('name="one"/>', 'name="one"><'+field+'/></testcase>'))
            with self.subTest(field=field), self.assertRaises(ValueError):
                verify(self.dir, {'A'})

    def test_invalid_xml(self):
        self.file.write_text('<testsuite')
        with self.assertRaises(ParseError):
            verify(self.dir, set())
