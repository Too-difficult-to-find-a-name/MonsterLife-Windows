"""Integration checks for the pinned native metadata audit; does not execute game code."""
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ('native-abi.json','native-symbols.jsonl','native-relocations.csv','compat-api.json','compat-api.csv')
# Baseline independently recorded by the earlier ELF-table inspector. Keep this
# small metadata baseline in source so the public tool bundle needs no old report.
BASELINE = dict(sha256='c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297',
    symbol_counts={'defined_FUNC':27823,'defined_NOTYPE':10,'defined_OBJECT':3152,'defined_SECTION':2,
                   'undefined_FUNC':327,'undefined_NOTYPE':1,'undefined_OBJECT':5},
    needed=['libstdc++.so','libGLESv2.so','liblog.so','libc.so','libm.so','libdl.so'],
    named_undefined_records=332, relocation_count=49964, defined_function_records_marked_thumb=0)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    source = ROOT/'research/native'
    repeated = ROOT/'build/native-audit-repeat'
    subprocess.run([sys.executable, '-B', str(ROOT/'tools/audit_native_compat.py'), '--output', str(repeated)],check=True)
    comparisons = {name:sha(source/name)==sha(repeated/name) for name in REPORTS}
    assert all(comparisons.values()), comparisons
    current = json.loads((source/'native-abi.json').read_text(encoding='utf-8'))
    prior = BASELINE
    library = current['libraries'][0]
    checks = {
        'one_elf_in_all_top_level_members':current['scan']['elf_count']==1 and current['scan']['files_magic_scanned']==4229,
        'package_counts_reconcile':current['scan']['entries']==4727 and sum(p['directories'] for p in current['packages'])==498,
        'packages_unchanged':all(p['unchanged_after_audit'] for p in current['packages']),
        'library_matches_previous_independent_parser':library['sha256']==prior['sha256'],
        'symbol_counts_match_previous_parser':library['symbol_counts']==prior['symbol_counts'],
        'needed_matches_previous_parser':library['needed']==prior['needed'],
        'import_count_matches_previous_parser':library['named_import_records']==prior['named_undefined_records']==332,
        'relocations_reconcile':library['relocation_count']==prior['relocation_count']==49964,
        'no_function_symbol_thumb_bit':library['defined_function_records_marked_thumb']==prior['defined_function_records_marked_thumb']==0,
    }
    apis = json.loads((source/'compat-api.json').read_text(encoding='utf-8'))
    checks['all_imports_classified_without_stubs'] = sum(apis['imports_by_category'].values())==332 and all(a['status']=='unimplemented' for a in apis['interfaces'])
    checks['jni_exports_separate_from_imports'] = apis['exports_by_category']=={'jni':57} and sum(a['direction']=='native_to_host' for a in apis['interfaces'])==332
    # Rejection tests ensure malformed input and a changed library do not silently become valid ELF metadata.
    spec=importlib.util.spec_from_file_location('native_audit',ROOT/'tools/audit_native_compat.py')
    module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    for label,data in [('bad_magic',b'NOT_ELF!'),('truncated_header',b'\x7fELF\x01\x01\x01\0')]:
        try:
            module.parse_elf(data, {'id':'negative-test'})
        except (ValueError,IndexError,module.struct.error):
            checks[label+'_rejected']=True
        else:
            checks[label+'_rejected']=False
    assert all(checks.values()), checks
    result=dict(status='passed',checks=checks,byte_identical_rerun=comparisons,
                scope='Metadata audit integration, deterministic output and invalid-input checks only; no game or compatibility API execution.')
    (source/'native-audit-validation.json').write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(dict(status='passed',checks=len(checks),identical_outputs=len(comparisons))))


if __name__=='__main__':
    main()
