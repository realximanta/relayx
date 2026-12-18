import unittest
from verify_tag_checks import passing_run


class TagChecks(unittest.TestCase):
    repo, sha = 'realximanta/relayx', 'a' * 40
    def run_case(self, rows):
        return passing_run(rows, self.repo, self.sha, 'workflow_dispatch')
    def sample(self, **kwargs):
        return dict(dict(head_repository=dict(full_name=self.repo), head_sha=self.sha,
                         event='workflow_dispatch', head_branch='main', id=500,
                         run_attempt=1, status='completed', conclusion='success'), **kwargs)
    def test_accepts_exact_passing_run(self):
        self.assertEqual(self.run_case([self.sample()]), 500)
    def test_rejects_other_commit_branch_fork_or_event(self):
        for field, val in [('head_sha', 'b'*40), ('head_branch', 'other'), ('event', 'pull_request'),
                           ('head_repository', {'full_name': 'unrelated/relayx'})]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.run_case([self.sample(**{field: val})])
    def test_latest_run_and_attempt_must_pass(self):
        for more in [self.sample(id=600, status='in_progress'),
                     self.sample(id=600, conclusion='cancelled'),
                     self.sample(run_attempt=2, conclusion='failure')]:
            with self.subTest(more=more), self.assertRaises(ValueError):
                self.run_case([self.sample(), more])
    def test_no_runs(self):
        with self.assertRaises(ValueError):
            self.run_case([])
