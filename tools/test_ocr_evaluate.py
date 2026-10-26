import importlib.util
from pathlib import Path
import unittest
spec = importlib.util.spec_from_file_location('ocr_evaluate', Path(__file__).with_name('ocr-evaluate.py'))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class MetricsTest(unittest.TestCase):
    def test_edit_counts_and_three_scripts(self):
        self.assertEqual(3, module.distance('kitten', 'sitting'))
        for lang, text in [('en', 'hello world'), ('ar', 'مرحبا عالم'), ('ur', 'سلام دنیا')]:
            result = module.evaluate([dict(language=lang, reference=text, prediction=text)])[lang]
            self.assertEqual(0, result['CER'])
            self.assertEqual(0, result['WER'])
            missing = module.evaluate([dict(language=lang, reference=text, prediction='')])[lang]
            self.assertEqual(1, missing['CER'])
            self.assertEqual(1, missing['WER'])
    def test_empty_references_rejected(self):
        with self.assertRaises(ValueError):
            module.evaluate([dict(language='en', reference='', prediction='hallucination')])

if __name__ == '__main__':
    unittest.main()
