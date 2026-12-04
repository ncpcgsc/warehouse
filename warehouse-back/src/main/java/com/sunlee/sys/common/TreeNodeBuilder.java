package com.sunlee.sys.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
/**
 * 把没有层级关系的集合变成有层级关系的集合
 * @Author: sunlee
 * @Date: 2026/01/20 16:31
 */
public class TreeNodeBuilder {
    public static List<TreeNode> build(List<TreeNode> treeNodes, Integer topPid) {
        List<TreeNode> nodes = new ArrayList<TreeNode>();
        for (TreeNode n1 : treeNodes) {
            // 注意：必须用 Objects.equals 比较 Integer，不能用 ==（>127 的值不命中常量池缓存，引用比较恒为 false）
            if (Objects.equals(n1.getPid(), topPid)){
                nodes.add(n1);
            }
            for (TreeNode n2 : treeNodes) {
                if (Objects.equals(n1.getId(), n2.getPid())){
                    n1.getChildren().add(n2);
                }
            }
        }
        return nodes;
    }
}
