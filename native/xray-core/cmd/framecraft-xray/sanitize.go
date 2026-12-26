package main

import (
	"encoding/json"
	"errors"
	"regexp"
	"strconv"
	"strings"

	"RawlineCore/mobile"
)

var outboundPathPattern = regexp.MustCompile(`outbounds\[(\d+)\]`)

func marshalConfig(root map[string]any) (string, error) {
	data, err := json.Marshal(root)
	if err != nil {
		return "", err
	}
	return string(data), nil
}

func selectorMemberRemover(root map[string]any, tag string) {
	if tag == "" {
		return
	}
	outbounds, ok := root["outbounds"].([]any)
	if !ok || len(outbounds) == 0 {
		return
	}
	selector, ok := outbounds[0].(map[string]any)
	if !ok {
		return
	}
	members, ok := selector["outbounds"].([]any)
	if !ok {
		return
	}
	kept := make([]any, 0, len(members))
	for _, item := range members {
		if name, ok := item.(string); ok && name == tag {
			continue
		}
		kept = append(kept, item)
	}
	selector["outbounds"] = kept
}

func pruneSingBox(config string) (string, error) {
	if err := mobile.CheckConfig(config); err == nil {
		return config, nil
	}
	var root map[string]any
	if err := json.Unmarshal([]byte(config), &root); err != nil {
		return config, errors.New("invalid sing-box config")
	}
	current := config
	lastErr := errors.New("invalid sing-box config")
	for attempt := 0; attempt < 200; attempt++ {
		checkErr := mobile.CheckConfig(current)
		if checkErr == nil {
			return current, nil
		}
		lastErr = checkErr
		match := outboundPathPattern.FindStringSubmatch(checkErr.Error())
		if match == nil {
			return current, checkErr
		}
		index, convErr := strconv.Atoi(match[1])
		if convErr != nil || index < 2 {
			return current, checkErr
		}
		outbounds, ok := root["outbounds"].([]any)
		if !ok || index >= len(outbounds) {
			return current, checkErr
		}
		removed, _ := outbounds[index].(map[string]any)
		tag, _ := removed["tag"].(string)
		root["outbounds"] = append(outbounds[:index], outbounds[index+1:]...)
		selectorMemberRemover(root, tag)
		next, marshalErr := marshalConfig(root)
		if marshalErr != nil {
			return current, marshalErr
		}
		current = next
	}
	return current, lastErr
}

func nodeIndexFromTag(tag string) (int, bool) {
	const prefix = "xray-out-"
	if !strings.HasPrefix(tag, prefix) {
		return 0, false
	}
	index, err := strconv.Atoi(strings.TrimPrefix(tag, prefix))
	return index, err == nil && index >= 0
}

func filterXrayReferences(root map[string]any, removed map[int]bool) {
	if inbounds, ok := root["inbounds"].([]any); ok {
		kept := make([]any, 0, len(inbounds))
		for _, raw := range inbounds {
			item, _ := raw.(map[string]any)
			tag, _ := item["tag"].(string)
			drop := false
			for index := range removed {
				if tag == "xray-in-"+strconv.Itoa(index) {
					drop = true
					break
				}
			}
			if !drop {
				kept = append(kept, raw)
			}
		}
		root["inbounds"] = kept
	}
	routing, ok := root["routing"].(map[string]any)
	if !ok {
		return
	}
	rules, ok := routing["rules"].([]any)
	if !ok {
		return
	}
	keptRules := make([]any, 0, len(rules))
	for _, raw := range rules {
		item, _ := raw.(map[string]any)
		tag, _ := item["outboundTag"].(string)
		drop := false
		for index := range removed {
			if tag == "xray-out-"+strconv.Itoa(index) {
				drop = true
				break
			}
		}
		if !drop {
			keptRules = append(keptRules, raw)
		}
	}
	routing["rules"] = keptRules
}

func removeSingBridges(config string, removed map[int]bool) (string, error) {
	if len(removed) == 0 {
		return config, nil
	}
	var root map[string]any
	if err := json.Unmarshal([]byte(config), &root); err != nil {
		return config, errors.New("invalid sing-box config")
	}
	outbounds, ok := root["outbounds"].([]any)
	if !ok {
		return config, nil
	}
	tags := make(map[string]bool, len(removed))
	for index := range removed {
		tags["node-"+strconv.Itoa(index)] = true
	}
	kept := make([]any, 0, len(outbounds))
	for _, raw := range outbounds {
		item, _ := raw.(map[string]any)
		tag, _ := item["tag"].(string)
		if tags[tag] {
			selectorMemberRemover(root, tag)
			continue
		}
		kept = append(kept, raw)
	}
	root["outbounds"] = kept
	return marshalConfig(root)
}

func pruneXray(xrayConfig string, singBoxConfig string) (string, string, error) {
	if xrayConfig == "" {
		return "", singBoxConfig, nil
	}
	if err := mobile.CheckXrayConfig(xrayConfig); err == nil {
		return xrayConfig, singBoxConfig, nil
	}
	var root map[string]any
	if err := json.Unmarshal([]byte(xrayConfig), &root); err != nil {
		return xrayConfig, singBoxConfig, errors.New("invalid Xray config")
	}
	outbounds, ok := root["outbounds"].([]any)
	if !ok {
		return xrayConfig, singBoxConfig, errors.New("invalid Xray config")
	}
	keptOutbounds := make([]any, 0, len(outbounds))
	removed := make(map[int]bool)
	for _, raw := range outbounds {
		item, ok := raw.(map[string]any)
		if !ok {
			continue
		}
		probe, err := json.Marshal(map[string]any{"outbounds": []any{item}})
		if err != nil || mobile.CheckXrayConfig(string(probe)) != nil {
			tag, _ := item["tag"].(string)
			if index, ok := nodeIndexFromTag(tag); ok {
				removed[index] = true
			}
			continue
		}
		keptOutbounds = append(keptOutbounds, raw)
	}
	if len(removed) == 0 {
		return xrayConfig, singBoxConfig, errors.New("invalid Xray config")
	}
	prunedSing, err := removeSingBridges(singBoxConfig, removed)
	if err != nil {
		return xrayConfig, singBoxConfig, err
	}
	if len(keptOutbounds) == 0 {
		if err := mobile.CheckConfig(prunedSing); err != nil {
			return xrayConfig, singBoxConfig, err
		}
		return "", prunedSing, nil
	}
	root["outbounds"] = keptOutbounds
	filterXrayReferences(root, removed)
	prunedXray, err := marshalConfig(root)
	if err != nil {
		return xrayConfig, singBoxConfig, err
	}
	if err := mobile.CheckXrayConfig(prunedXray); err != nil {
		return xrayConfig, singBoxConfig, err
	}
	if err := mobile.CheckConfig(prunedSing); err != nil {
		return xrayConfig, singBoxConfig, err
	}
	return prunedXray, prunedSing, nil
}
