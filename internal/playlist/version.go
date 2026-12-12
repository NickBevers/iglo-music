package playlist

import "strings"

func matchesVersion(header, version string) bool {
	header = strings.TrimSpace(header)
	if header == "" || header == "*" {
		return true
	}
	start := 0
	quoted := false
	for i, c := range header {
		switch {
		case c == '"':
			quoted = !quoted
		case c == ',' && !quoted:
			if matchesTag(header[start:i], version) {
				return true
			}
			start = i + 1
		}
	}
	return matchesTag(header[start:], version)
}

func matchesTag(tag, version string) bool {
	tag = strings.TrimSpace(tag)
	if len(tag) >= 2 && tag[0] == '"' && tag[len(tag)-1] == '"' {
		tag = tag[1 : len(tag)-1]
	}
	return strings.EqualFold(tag, version)
}
