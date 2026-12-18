"""Regression checks for the incident, geo and works contract slice (SCRUM-334)."""

import re
import unittest
from pathlib import Path


CONTRACTS = Path(__file__).resolve().parents[1] / "contracts"
EVENTS = {
    name: (CONTRACTS / f"events/{name}-v1.asyncapi.yaml").read_text(encoding="utf-8")
    for name in ("incident", "geo", "works")
}
COORDINATES = re.compile(r"latitude|longitude|accuracy[A-Z_]\w*:|GeoPoint")


def _schema(source, name):
    block = source.split("  schemas:", 1)[1]
    match = re.search(rf"^    {name}:\n((?:      .*\n)+)", block, re.M)
    assert match is not None, name
    return match.group(1)


def _required(source, name):
    return set(re.search(r"^          required: \[([^\]]*)\]", _schema(source, name), re.M)
               .group(1).split(", "))


class IncidentGeoWorksContractDesignTest(unittest.TestCase):
    def test_required_event_payloads(self):
        expected = {
            ("incident", "IncidentReported"): {"incidentRef", "category", "location"},
            ("incident", "IncidentStatusChanged"): {"incidentRef", "recipientRef", "status"},
            ("geo", "LocationValidated"): {"incidentRef", "parishRef", "territoryVersion"},
            ("geo", "LocationRejected"): {"incidentRef", "reasonCode"},
            ("works", "WorkPublished"): {"workRef", "parishRef", "publicationVersion"},
        }
        for (owner, event), fields in expected.items():
            with self.subTest(event=event):
                self.assertEqual(fields, _required(EVENTS[owner], event))

    def test_only_incident_reported_carries_coordinates(self):
        for owner in ("geo", "works"):
            with self.subTest(owner=owner):
                self.assertIsNone(COORDINATES.search(EVENTS[owner]))
        self.assertNotRegex(_schema(EVENTS["incident"], "IncidentStatusChanged"), COORDINATES)
        self.assertIn("GeoPoint", _schema(EVENTS["incident"], "IncidentReported"))

    def test_location_topic_and_dead_letter_are_geo_only_for_24_hours(self):
        channels = EVENTS["incident"].split("channels:", 1)[1].split("  incidentStatusChanged:", 1)[0]
        self.assertEqual(2, channels.count("x-sumak-consumers: [geo-svc]"))
        self.assertEqual(2, channels.count("retention.ms: 86400000"))

    def test_incident_states_and_command_controls(self):
        proto = (CONTRACTS / "protobuf/incident/v1/incident_service.proto").read_text()
        graphql = (CONTRACTS / "graphql/incident-v1.graphqls").read_text()
        for state in ("VALIDATING", "REJECTED"):
            self.assertIn(f"INCIDENT_STATUS_{state}", proto)
            self.assertIn(f"  {state}\n", graphql)
        self.assertRegex(proto, r"\bstring command_id\s*=")
        works = (CONTRACTS / "protobuf/works/v1/works_service.proto").read_text()
        self.assertRegex(works, r"\bint64 expected_version\s*=")
        self.assertRegex(works, r"\bstring command_id\s*=")


if __name__ == "__main__":
    unittest.main()
