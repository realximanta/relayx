"""Require a real, passing Android/JVM JUnit XML result for every named suite."""
import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

# Keep these release-critical suites explicit; removing a source file must not
# quietly shrink the checks. Add new suites here when they become release gates.
REQUIRED = {
    'jvm': {
        'com.relayx.app.AuthStateTest',
        'com.relayx.app.LibraryInfoTest',
        'com.relayx.app.chats.data.ChatDirectoryTest',
        'com.relayx.app.ui.chats.ChatIndexControllerTest',
        'com.relayx.app.messaging.MessageThreadTest',
        'com.relayx.app.media.MediaBoundsTest',
        'com.relayx.app.media.DraftReservationsTest',
        'com.relayx.app.privacy.PrivacyManifestTest',
        'com.relayx.app.appearance.AppearanceSettingsTest',
        'com.relayx.app.wallpaper.WallpaperFilesTest',
        'com.relayx.app.profiles.TelegramProfilesTest',
        'com.relayx.app.links.safebrowser.LinkPolicyTest',
        'com.relayx.app.tools.ToolsTest',
    },
    'device': {
        'com.relayx.app.FoundationTest',
        'com.relayx.app.releaseqa.ReleaseNavigationTest',
        'com.relayx.app.NativeAuthLifecycleTest',
        'com.relayx.app.AccountVaultTest',
        'com.relayx.app.ui.chats.ChatIndexScreenTest',
        'com.relayx.app.ui.ConversationScreenTest',
        'com.relayx.app.ui.settings.AppearanceScreenTest',
        'com.relayx.app.wallpaper.WallpaperImageTest',
        'com.relayx.app.appearance.AppearanceThemeTest',
        'com.relayx.app.profiles.ProfileScreenTest',
        'com.relayx.app.links.safebrowser.BrowserIntentTest',
        'com.relayx.app.tools.DeveloperToolsScreenTest',
    },
}


def verify(directory, required):
    suites, count = set(), 0
    for xml in sorted(directory.rglob('TEST-*.xml')):
        doc = ET.parse(xml)
        for suite in doc.iter('testsuite'):
            for field in ('failures', 'errors', 'skipped', 'disabled'):
                if int(suite.get(field, '0')) != 0:
                    raise ValueError(f'Non-passing suite in {xml.name}')
        for case in doc.iter('testcase'):
            if any(case.find(x) is not None for x in ('failure', 'error', 'skipped')):
                raise ValueError(f'Non-passing test in {xml.name}')
            classname, name = case.get('classname'), case.get('name')
            if not classname or not name:
                raise ValueError(f'Missing test identity in {xml.name}')
            count += 1
            suites.add(classname)
    if not count:
        raise ValueError('No executed test cases in the expected report directory')
    missing = required - suites
    if missing:
        raise ValueError('Missing required test classes: ' + ', '.join(sorted(missing)))
    return count, len(suites)


if __name__ == '__main__':
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('type', choices=REQUIRED)
    args.add_argument('directory', type=Path)
    opt = args.parse_args()
    try:
        cases, suites = verify(opt.directory, REQUIRED[opt.type])
    except (ET.ParseError, OSError, ValueError) as exc:
        sys.exit(f'{opt.type}: {exc}')
    print(f'{opt.type}: {cases} test executions across {suites} passing suites')
