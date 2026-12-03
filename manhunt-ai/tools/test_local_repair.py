"""Offline tests: no model, network, subscriptions, or game world required."""
import json
import pathlib
import tempfile
import unittest
from unittest.mock import patch
import local_repair as r

class LocalRepairTest(unittest.TestCase):
    def test_log_filter(self):
        with tempfile.TemporaryDirectory() as d:
            f=pathlib.Path(d)/"trace.jsonl"
            lines=[]
            for skill in ("MIXED","NATURAL_WOOD","CITY_SALVAGE"):
                for _ in range(3):
                    lines.append({"type":"learning_outcome","detail":f"context=WOOD_CITY_OVERWORLD skill={skill} reward=-1.5 reason=test"})
            lines.append({"type":"learning_outcome","detail":"context=WOOD_CITY_OVERWORLD skill=INVALID reward=-4"})
            lines.append({"type":"chat","detail":"context=WOOD_CITY_OVERWORLD skill=MIXED reward=-4"})
            f.write_text("\n".join(map(json.dumps,lines)))
            result=r.collect(f)
            self.assertEqual(len(result["WOOD_CITY_OVERWORLD"]),3)
            self.assertEqual(result["WOOD_CITY_OVERWORLD"]["MIXED"]["trials"],3)
    def test_local_model_only(self):
        def fake(path,body=None,timeout=None):
            if path=="/api/tags":
                return {"models":[{"name":"qwen3-coder:30b","size":19000000000,"remote_host":"cloud"},
                                  {"name":"qwen2.5-coder:7b","size":4700000000}]}
            return {"details":{"format":"gguf"}}
        with patch.object(r,"local_api",side_effect=fake):
            self.assertEqual(r.verified_model("auto"),"qwen2.5-coder:7b")
            with self.assertRaises(RuntimeError):r.verified_model("qwen3-coder:30b")
    def test_reject_external_endpoint(self):
        with self.assertRaises(ValueError):r.local_api("https://example.com")
    def test_exact_patch_and_apply(self):
        p=r.ROOT+"SurvivorWork.java"
        original={p:"class Example {\n    int count = 1;\n}\n"}
        plan={"reason":"counter", "edits":[{"path":p,"old":"int count = 1;","new":"int count = 2;"}]}
        changed=r.validate_plan(plan,original,{p})
        self.assertIn("count = 2",changed[p])
        r.check_patch(original,r.make_patch(original,changed))
    def test_reject_wrong_and_unsafe_edits(self):
        p=r.ROOT+"SurvivorWork.java"
        original={p:"class Example { int count = 1; }\n"}
        for path,old,new in [("../config", "int count = 1;", "int count = 2;"),
                             (p,"int count = 7;","int count = 2;"),
                             (p,"int count = 1;","ProcessBuilder p = null;")]:
            with self.assertRaises(ValueError):
                r.validate_plan({"reason":"test","edits":[{"path":path,"old":old,"new":new}]},original,{p})
    def test_no_evidence_no_model_call(self):
        from types import SimpleNamespace
        with tempfile.TemporaryDirectory() as d:
            args=SimpleNamespace(log=pathlib.Path(d)/"absent.jsonl")
            with patch.object(r,"local_api") as api:
                self.assertEqual(r.cycle(args),"no unresolved multi-skill incident")
                api.assert_not_called()

if __name__=="__main__":
    unittest.main()
