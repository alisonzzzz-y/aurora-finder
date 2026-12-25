"""Offline tests for the production read-only smoke check."""

import socket
import unittest
import urllib.error
from unittest.mock import patch

from smoke_production import DEFAULT_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS, WAKE_ATTEMPTS, SmokeCheck


class SmokeCheckTest(unittest.TestCase):
    def test_timeout_allows_for_free_instance_wake_up(self):
        self.assertGreaterEqual(DEFAULT_TIMEOUT_SECONDS, 50)
        self.assertLessEqual(DEFAULT_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS)

    def test_happy_path_checks_facts_for_the_unique_irish_city_without_calling_ai(self):
        check = SmokeCheck("https://api.example")
        place = {"id": 42, "name": "Dublin", "country": "Ireland"}
        results = {
            "/actuator/health": {"status": 200, "body": {"status": "UP"}},
            "/api/v1/locations?q=Dublin": {"status": 200, "body": [place]},
            "/api/v1/facts/42": {"status": 200, "body": {"outlook": {
                "location": {"id": 42}, "nights": [{}, {}, {}]
            }}},
            "/api/v1/aurora-map": {"status": 200, "body": {
                "status": "CURRENT", "points": [{}],
                "observationTime": "2026-09-29T09:03:00Z",
                "forecastTime": "2026-09-29T10:31:00Z"
            }},
            "/api/v1/kp-index": {"status": 200, "body": {"records": [{}]}},
            "/api/v1/geomagnetic-storm-forecast": {"status": 200, "body": {"days": [{}]}},
            "/api/v1/weather-forecast?latitude=53.33306&longitude=-6.24889&timezone=Europe%2FDublin": {
                "status": 200, "body": {
                    "source": "MET Norway", "retrievedAt": "2026-09-30T09:00:00Z",
                    "expiresAt": "2026-09-30T10:00:00Z", "requestedLatitude": 53.33306,
                    "requestedLongitude": -6.24889,
                    "cloudForecast": [{"validAt": "2026-09-30T09:00:00Z", "cloudCoverPercent": 42.0}],
                },
            },
            "/api/v1/geomagnetic-warnings": {"status": 200, "body": {
                "warnings": [], "stormWatchDays": [], "source": "NOAA SWPC",
                "retrievedAt": "2026-09-30T09:00:00Z",
            }},
        }
        with patch.object(check, "get_json", side_effect=lambda path: results[path]):
            report = check.run()
        self.assertTrue(report["passed"])
        self.assertEqual("/api/v1/facts/42", report["checks"][2]["path"])
        self.assertIn("AI/model not called", report["scope"])
        self.assertNotIn("body", report["checks"][0])
        self.assertEqual(1, report["checks"][1]["summary"]["irishDublinMatches"])
        self.assertEqual(3, report["checks"][2]["summary"]["nightCount"])
        self.assertEqual(8, len(report["checks"]))
        self.assertEqual(1, report["checks"][6]["summary"]["cloudValueCount"])
        self.assertEqual(0, report["checks"][7]["summary"]["warningCount"])

    def test_ambiguous_irish_city_fails_safely_without_facts_request(self):
        check = SmokeCheck("https://api.example")
        places = [
            {"id": 1, "name": "Dublin", "country": "Ireland"},
            {"id": 2, "name": "Dublin", "country": "Ireland"},
        ]
        seen = []

        def get_json(path):
            seen.append(path)
            if path == "/actuator/health":
                return {"status": 200, "body": {"status": "UP"}}
            if path.startswith("/api/v1/locations?"):
                return {"status": 200, "body": places}
            return {"status": 200, "body": {}}

        with patch.object(check, "get_json", side_effect=get_json):
            report = check.run()
        self.assertFalse(report["passed"])
        self.assertNotIn("/api/v1/facts/1", seen)
        self.assertEqual("expected_one_irish_dublin_candidate", report["checks"][1]["error"])
        self.assertTrue(report["checks"][2]["skipped"])

    def test_missing_location_id_is_not_selected_or_used_in_a_request(self):
        check = SmokeCheck("https://api.example")
        seen = []

        def get_json(path):
            seen.append(path)
            if path == "/actuator/health":
                return {"status": 200, "body": {"status": "UP"}}
            if path.startswith("/api/v1/locations?"):
                return {"status": 200, "body": [{"name": "Dublin", "country": "Ireland"}]}
            return {"status": 200, "body": {}}

        with patch.object(check, "get_json", side_effect=get_json):
            report = check.run()
        self.assertFalse(report["passed"])
        self.assertFalse(any(path.startswith("/api/v1/facts/") for path in seen))

    def test_a_sleeping_instance_is_given_time_to_start(self):
        check = SmokeCheck("https://api.example")
        slow = {"status": None, "error": "timeout", "duration_ms": 65000}
        awake = {"status": 200, "body": {"status": "UP"}, "duration_ms": 50000}
        with patch.object(check, "get_json", side_effect=[slow, awake]):
            health = check.check_health()
        self.assertNotIn("error", health)
        self.assertEqual(2, health["wake_attempts"])
        self.assertEqual(115000, health["wake_wait_ms"])

    def test_waiting_for_a_sleeping_instance_is_bounded(self):
        check = SmokeCheck("https://api.example")
        slow = {"status": None, "error": "timeout", "duration_ms": 65000}
        with patch.object(check, "get_json", return_value=slow) as request:
            self.assertEqual("timeout", check.check_health()["error"])
        self.assertEqual(WAKE_ATTEMPTS, request.call_count)

    def test_a_real_health_failure_is_not_retried(self):
        check = SmokeCheck("https://api.example")
        with patch.object(check, "get_json", return_value={"status": 500, "error": "http_error"}) as request:
            self.assertEqual("http_error", check.check_health()["error"])
        self.assertEqual(1, request.call_count)

    def test_health_must_be_up(self):
        check = SmokeCheck("https://api.example")
        with patch.object(check, "get_json", return_value={"status": 200, "body": {"status": "DOWN"}}):
            result = check.check("/actuator/health", dict, lambda body: body.get("status") == "UP")
        self.assertEqual("unexpected_response_content", result["error"])

    def test_success_status_with_empty_data_fails_content_validation(self):
        self.assertFalse(SmokeCheck.validate_aurora_map({"status": "CURRENT", "points": []}))
        self.assertFalse(SmokeCheck.validate_kp_index({"records": []}))
        self.assertFalse(SmokeCheck.validate_storm_forecast({"days": []}))
        self.assertFalse(SmokeCheck.validate_facts(
            {"outlook": {"location": {"id": 42}, "nights": [{}, {}]}}, 42
        ))

    def test_fact_validation_requires_the_requested_location_and_three_nights(self):
        body = {"outlook": {"location": {"id": 42}, "nights": [{}, {}, {}]}}
        self.assertTrue(SmokeCheck.validate_facts(body, 42))
        self.assertFalse(SmokeCheck.validate_facts(body, 43))

    def test_weather_forecast_accepts_missing_values_but_rejects_invalid_percentages(self):
        body = {
            "source": "MET Norway", "retrievedAt": "2026-09-30T09:00:00Z",
            "expiresAt": "2026-09-30T10:00:00Z", "requestedLatitude": 53.333,
            "requestedLongitude": -6.2488,
            "cloudForecast": [{"validAt": "2026-09-30T09:00:00Z", "cloudCoverPercent": None}],
        }
        self.assertTrue(SmokeCheck.validate_weather_forecast(body))
        body["cloudForecast"][0]["cloudCoverPercent"] = 101
        self.assertFalse(SmokeCheck.validate_weather_forecast(body))

    def test_warning_validation_accepts_empty_warning_lists(self):
        body = {"warnings": [], "stormWatchDays": [], "source": "NOAA SWPC",
                "retrievedAt": "2026-09-30T09:00:00Z"}
        self.assertTrue(SmokeCheck.validate_geomagnetic_warnings(body))
        body["warnings"] = None
        self.assertFalse(SmokeCheck.validate_geomagnetic_warnings(body))

    def test_fact_summary_shows_compared_source_windows_when_no_overlap(self):
        body = {
            "outlook": {"nights": [{}]},
            "auroraActivity": {"status": "CURRENT", "scopeStartUtc": "2026-09-29T09:03:00Z",
                               "scopeEndUtc": "2026-09-29T10:31:00Z"},
            "cloudForecast": {"status": "CURRENT", "scopeStartUtc": "2026-09-29T11:00:00Z",
                              "scopeEndUtc": "2026-09-30T11:00:00Z"},
            "solarDarkness": {"status": "CURRENT"},
            "coverage": {"status": "NO_OVERLAP", "cloudPointsWithValuesInsideShortRange": 0},
        }
        summary = SmokeCheck.summarize("/api/v1/facts/42", body)
        self.assertEqual("NO_OVERLAP", summary["coverageStatus"])
        self.assertEqual("2026-09-29T09:03:00Z", summary["auroraWindowUtc"]["start"])
        self.assertEqual("2026-09-29T11:00:00Z", summary["cloudForecastWindowUtc"]["start"])
        self.assertEqual(0, summary["overlappingCloudPointCount"])

    def test_dns_failures_are_reported_with_a_safe_diagnostic(self):
        check = SmokeCheck("https://api.example")
        failure = urllib.error.URLError(socket.gaierror(8, "nodename nor servname provided"))
        with patch("smoke_production.urllib.request.urlopen", side_effect=failure):
            result = check.get_json("/health")
        self.assertEqual("dns_error", result["error"])
        self.assertIn("nodename", result["error_detail"])
        self.assertNotIn("api.example", result["error_detail"])

    def test_timeouts_are_classified_separately_from_dns_failures(self):
        check = SmokeCheck("https://api.example")
        with patch("smoke_production.urllib.request.urlopen", side_effect=TimeoutError("timed out")):
            result = check.get_json("/health")
        self.assertEqual("timeout", result["error"])
        self.assertEqual("timed out", result["error_detail"])

    def test_invalid_json_is_reported_as_failure(self):
        check = SmokeCheck("https://api.example")
        response = unittest.mock.MagicMock()
        response.status = 200
        response.read.return_value = b"not-json"
        response.__enter__.return_value = response
        with patch("smoke_production.urllib.request.urlopen", return_value=response):
            result = check.get_json("/health")
        self.assertEqual("invalid_json", result["error"])
        self.assertEqual(200, result["status"])
        self.assertGreaterEqual(result["duration_ms"], 0)


if __name__ == "__main__":
    unittest.main()
