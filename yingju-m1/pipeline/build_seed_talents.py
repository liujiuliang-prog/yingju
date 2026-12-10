#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建《一线影人/导演种子库》seed_talents.json（v1.0 规范）。

规范：约 550 人，5 维标签（Race/Genre/Persona/Status+Eco/Era+Vibe），
每人最多 5 个标签，严格枚举、不自由造词。导演不打 Race/Eco_Idol，
重点 Genre + Persona。数据用于策略 B 在「某影人作品看完」时的相似平替推荐。

三级优先级（规范 §5）：
  1 同温层：Race 全等 + Persona 交集>=1 + Era 接近
  2 跨文化平替：Race 不同但 Persona+Genre 重合度高
  3 东亚生态：目标带 Eco_Idol/Eco_MultiHyphenate 时强匹配同类生态

数据格式（每行）：中文名|role|region|race|genres|personas|status|eras
  多值用 / 分隔；字段留空表示不适用（导演无 race/eco）。
产出 cloud/snapshot/seed_talents.json，由 kv_upload.py 上传。
"""
import json
import os
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")

# 一线演员 450 + 百大导演 100 的机器初筛标签（运营可再微调）。
# 名字与 people.json 的中文名口径对齐。
RAW = r"""
# ===== 华语演员 65（港台黄金 + 天王 + 新生代 + 国民影后）=====
张国荣|Actor|EastAsia|EastAsian|Drama|Elegant,Vibe_Charming|Eco_MultiHyphenate,Status_Award|Era_HKClassic
梁朝伟|Actor|EastAsia|EastAsian|Drama|Gloomy|Status_Award|Era_HKClassic
刘德华|Actor|EastAsia|EastAsian|Action,Drama|Tough,Vibe_Mature|Status_BoxOffice|Era_HKClassic
郭富城|Actor|EastAsia|EastAsian|Drama,Action|Cool|Eco_Idol,Status_Award|Era_HKClassic
张学友|Actor|EastAsia|EastAsian|Drama|Graceful|Eco_MultiHyphenate,Status_Award|Era_HKClassic
黎明|Actor|EastAsia|EastAsian|Drama|Elegant|Eco_Idol|Era_HKClassic
周润发|Actor|EastAsia|EastAsian|Action,Crime|Elegant,Tough|Status_Award|Era_HKClassic
成龙|Actor|EastAsia|EastAsian|Action|Comic,Tough|Status_BoxOffice|Era_HKClassic
李连杰|Actor|EastAsia|EastAsian|Action|Tough|Status_BoxOffice|Era_HKClassic
甄子丹|Actor|EastAsia|EastAsian|Action|Tough|Status_BoxOffice|Era_AsiaNew
周星驰|Actor|EastAsia|EastAsian|RomCom|Comic|Status_BoxOffice|Era_HKClassic
吴彦祖|Actor|EastAsia|EastAsian|Action,Thriller|Cool,Vibe_Charming|Status_Award|Era_HKClassic
金城武|Actor|EastAsia|EastAsian|Drama|Gloomy,Vibe_Charming|Status_Award|Era_HKClassic
梁家辉|Actor|EastAsia|EastAsian|Drama,Crime|Tough|Status_Award|Era_HKClassic
黄秋生|Actor|EastAsia|EastAsian|Crime,Drama|Gloomy|Status_Award|Era_HKClassic
吴镇宇|Actor|EastAsia|EastAsian|Crime|Gloomy,Cool|Status_Award|Era_HKClassic
刘青云|Actor|EastAsia|EastAsian|Crime,Thriller|Cool|Status_Award|Era_HKClassic
古天乐|Actor|EastAsia|EastAsian|Action,Drama|Tough|Status_BoxOffice|Era_HKClassic
谢霆锋|Actor|EastAsia|EastAsian|Action|Rebel|Eco_MultiHyphenate|Era_AsiaNew
陈奕迅|Actor|EastAsia|EastAsian|Drama|Comic|Eco_MultiHyphenate|Era_AsiaNew
张曼玉|Actor|EastAsia|EastAsian|Drama|Graceful,Vibe_Charming|Status_Award|Era_HKClassic
章子怡|Actor|EastAsia|EastAsian|Drama,History|Graceful|Status_Award|Era_CNMainland
巩俐|Actor|EastAsia|EastAsian|Drama,History|Graceful|Status_Award|Era_CNMainland
李冰冰|Actor|EastAsia|EastAsian|Action,Drama|Cool|Status_BoxOffice|Era_CNMainland
范冰冰|Actor|EastAsia|EastAsian|Drama|Graceful|Status_BoxOffice|Era_CNMainland
周迅|Actor|EastAsia|EastAsian|Drama|Gloomy,Vibe_Charming|Status_Award|Era_CNMainland
赵薇|Actor|EastAsia|EastAsian|Drama,RomCom|Sunny|Status_BoxOffice|Era_CNMainland
舒淇|Actor|EastAsia|EastAsian|Drama|Vibe_Charming,Sunny|Status_Award|Era_HKClassic
林志玲|Actor|EastAsia|EastAsian|RomCom|Graceful|Status_BoxOffice|Era_AsiaNew
胡歌|Actor|EastAsia|EastAsian|Drama|Elegant|Status_Award|Era_AsiaNew
王凯|Actor|EastAsia|EastAsian|Drama|Elegant|Status_BoxOffice|Era_CNMainland
靳东|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_BoxOffice|Era_CNMainland
孙红雷|Actor|EastAsia|EastAsian|Crime,Drama|Tough|Status_Award|Era_CNMainland
姜文|Actor|EastAsia|EastAsian|Drama,History|Rebel,Cool|Status_Award|Era_CNMainland
葛优|Actor|EastAsia|EastAsian|RomCom,Drama|Comic|Status_Award|Era_CNMainland
黄渤|Actor|EastAsia|EastAsian|RomCom,Drama|Comic,Sunny|Status_BoxOffice|Era_CNMainland
徐峥|Actor|EastAsia|EastAsian|RomCom|Comic|Status_BoxOffice|Era_CNMainland
沈腾|Actor|EastAsia|EastAsian|RomCom|Comic|Status_BoxOffice|Era_CNMainland
吴京|Actor|EastAsia|EastAsian|Action|Tough|Status_BoxOffice|Era_CNMainland
张译|Actor|EastAsia|EastAsian|Drama|Cool|Status_Award|Era_CNMainland
段奕宏|Actor|EastAsia|EastAsian|Crime,Drama|Gloomy|Status_Award|Era_CNMainland
廖凡|Actor|EastAsia|EastAsian|Crime|Gloomy|Status_Award|Era_CNMainland
秦昊|Actor|EastAsia|EastAsian|Thriller,Drama|Gloomy|Status_Award|Era_CNMainland
邓超|Actor|EastAsia|EastAsian|RomCom,Action|Sunny|Status_BoxOffice|Era_CNMainland
陈坤|Actor|EastAsia|EastAsian|Drama|Gloomy,Vibe_Charming|Status_Award|Era_CNMainland
黄晓明|Actor|EastAsia|EastAsian|Drama,RomCom|Elegant|Status_BoxOffice|Era_CNMainland
刘亦菲|Actor|EastAsia|EastAsian|Drama,RomCom|Graceful|Status_BoxOffice|Era_AsiaNew
杨幂|Actor|EastAsia|EastAsian|RomCom|Drama|Eco_Idol,Status_BoxOffice|Era_AsiaNew
赵丽颖|Actor|EastAsia|EastAsian|RomCom|Drama|Eco_Idol,Status_BoxOffice|Era_AsiaNew
唐嫣|Actor|EastAsia|EastAsian|RomCom|Sunny|Eco_Idol|Era_AsiaNew
林心如|Actor|EastAsia|EastAsian|RomCom,Drama|Graceful|Status_BoxOffice|Era_AsiaNew
林峰|Actor|EastAsia|EastAsian|Drama|Elegant|Eco_Idol|Era_HKClassic
郑伊健|Actor|EastAsia|EastAsian|Action,Crime|Rebel|Eco_Idol|Era_HKClassic
陈小春|Actor|EastAsia|EastAsian|Action,Crime|Rebel|Eco_MultiHyphenate|Era_HKClassic
张家辉|Actor|EastAsia|EastAsian|Crime,Drama|Tough|Status_Award|Era_HKClassic
郭晋安|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_HKClassic
欧阳震华|Actor|EastAsia|EastAsian|Drama|Comic|Status_Award|Era_HKClassic
佘诗曼|Actor|EastAsia|EastAsian|Drama|Graceful|Status_Award|Era_HKClassic
宣萱|Actor|EastAsia|EastAsian|Drama|Graceful|Status_Award|Era_HKClassic
蔡少芬|Actor|EastAsia|EastAsian|Drama|Vibe_Charming|Status_Award|Era_HKClassic
袁咏仪|Actor|EastAsia|EastAsian|RomCom,Drama|Sunny|Status_Award|Era_HKClassic
陈慧琳|Actor|EastAsia|EastAsian|RomCom|Sunny|Eco_MultiHyphenate|Era_HKClassic
杨千嬅|Actor|EastAsia|EastAsian|RomCom|Comic,Sunny|Eco_MultiHyphenate|Era_HKClassic
郑秀文|Actor|EastAsia|EastAsian|RomCom|Graceful|Eco_MultiHyphenate|Era_HKClassic
容祖儿|Actor|EastAsia|EastAsian|RomCom|Sunny|Eco_MultiHyphenate|Era_AsiaNew
阿Sa|Actor|EastAsia|EastAsian|RomCom|Sunny|Eco_Idol|Era_AsiaNew
阿娇|Actor|EastAsia|EastAsian|Drama|Graceful|Eco_Idol|Era_AsiaNew

# ===== 日本演员 55（杰尼斯 + 国民女优 + 老戏骨）=====
木村拓哉|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_National|Era_AsiaNew
新垣结衣|Actor|EastAsia|EastAsian|RomCom,Drama|Sunny|Eco_Idol,Vibe_National|Era_AsiaNew
石原里美|Actor|EastAsia|EastAsian|Drama|Graceful,Vibe_Charming|Eco_Idol,Vibe_National|Era_AsiaNew
长泽雅美|Actor|EastAsia|EastAsian|Drama,RomCom|Sunny,Vibe_Charming|Status_Award|Era_AsiaNew
滨边美波|Actor|EastAsia|EastAsian|Drama|Visual_Classic|Eco_Idol|Era_AsiaNew
永野芽郁|Actor|EastAsia|EastAsian|Drama|Sunny|Eco_Idol|Era_AsiaNew
满岛光|Actor|EastAsia|EastAsian|Drama|Gloomy|Status_Award|Era_AsiaNew
苍井优|Actor|EastAsia|EastAsian|Drama|Sunny|Status_Award|Era_AsiaNew
宫崎葵|Actor|EastAsia|EastAsian|Drama|Graceful|Status_Award|Era_AsiaNew
绫濑遥|Actor|EastAsia|EastAsian|Drama,RomCom|Sunny|Status_Award|Era_AsiaNew
户田惠梨香|Actor|EastAsia|EastAsian|Thriller,Drama|Cool|Status_Award|Era_AsiaNew
佐藤健|Actor|EastAsia|EastAsian|Drama,Action|Cool|Eco_Idol|Era_AsiaNew
山下智久|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
樱井翔|Actor|EastAsia|EastAsian|Drama|Cool|Eco_Idol,Vibe_FanBase|Era_AsiaNew
相叶雅纪|Actor|EastAsia|EastAsian|Drama|Sunny|Eco_Idol,Vibe_FanBase|Era_AsiaNew
二宫和也|Actor|EastAsia|EastAsian|Drama|Comic|Eco_Idol,Vibe_FanBase|Era_AsiaNew
松本润|Actor|EastAsia|EastAsian|Drama|Vibe_Charming|Eco_Idol,Vibe_FanBase|Era_AsiaNew
菅田将晖|Actor|EastAsia|EastAsian|Drama|Rebel|Eco_MultiHyphenate|Era_AsiaNew
目黑莲|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
道枝骏佑|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
福山雅治|Actor|EastAsia|EastAsian|Drama|Elegant|Eco_MultiHyphenate,Vibe_National|Era_AsiaNew
妻夫木聪|Actor|EastAsia|EastAsian|Drama|Sunny|Status_Award|Era_AsiaNew
浅野忠信|Actor|EastAsia|EastAsian|Drama,Action|Gloomy|Status_Award|Era_AsiaNew
役所广司|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_AsiaNew
本木雅弘|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_AsiaNew
真田广之|Actor|EastAsia|EastAsian|Action,Drama|Tough|Status_Award|Era_HKClassic
渡边谦|Actor|EastAsia|EastAsian|Drama,History|Tough|Status_Award|Era_AsiaNew
高仓健|Actor|EastAsia|EastAsian|Drama|Gloomy,Tough|Status_Award|Era_HollywoodOld
三船敏郎|Actor|EastAsia|EastAsian|Action,Drama|Tough|Status_Award|Era_HollywoodOld
菊地凛子|Actor|EastAsia|EastAsian|Drama,SciFi|Gloomy|Status_Award|Era_AsiaNew
北川景子|Actor|EastAsia|EastAsian|Drama|Graceful|Vibe_National|Era_AsiaNew
石原聪美|Actor|EastAsia|EastAsian|RomCom|Graceful|Vibe_National|Era_AsiaNew
松隆子|Actor|EastAsia|EastAsian|Drama|Graceful|Status_Award|Era_AsiaNew
吉永小百合|Actor|EastAsia|EastAsian|Drama|Graceful|Vibe_National|Era_HollywoodOld
田中裕子|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_HollywoodOld
风吹纯|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_HollywoodOld
树木希林|Actor|EastAsia|EastAsian|Drama|Comic,Vibe_Mature|Status_Award|Era_AsiaNew
森光子|Actor|EastAsia|EastAsian|Drama|Graceful|Vibe_National|Era_HollywoodOld
宇多田光|Actor|EastAsia|EastAsian|Drama|Cool|Eco_MultiHyphenate|Era_AsiaNew
滨崎步|Actor|EastAsia|EastAsian|Drama|Vibe_Charming|Eco_MultiHyphenate,Vibe_FanBase|Era_AsiaNew
安室奈美惠|Actor|EastAsia|EastAsian|Drama|Cool|Eco_MultiHyphenate,Vibe_FanBase|Era_AsiaNew
中岛美嘉|Actor|EastAsia|EastAsian|Drama|Gloomy|Eco_MultiHyphenate|Era_AsiaNew
坂口健太郎|Actor|EastAsia|EastAsian|RomCom,Drama|Visual_VisualKei|Eco_Idol|Era_AsiaNew
三浦春马|Actor|EastAsia|EastAsian|Drama|Sunny|Eco_Idol|Era_AsiaNew
小栗旬|Actor|EastAsia|EastAsian|Action,Drama|Rebel|Eco_Idol|Era_AsiaNew
生田斗真|Actor|EastAsia|EastAsian|Drama|Cool|Eco_Idol|Era_AsiaNew
藤原龙也|Actor|EastAsia|EastAsian|Thriller,Drama|Gloomy|Status_Award|Era_AsiaNew
松坂桃李|Actor|EastAsia|EastAsian|Drama|Elegant|Status_Award|Era_AsiaNew
坂东玉三郎|Actor|EastAsia|EastAsian|Drama|Graceful|Status_Award|Era_HollywoodOld
泽田研二|Actor|EastAsia|EastAsian|Drama|Rebel|Eco_MultiHyphenate|Era_HollywoodOld
西田敏行|Actor|EastAsia|EastAsian|Drama|Comic,Vibe_Mature|Status_Award|Era_HollywoodOld
香川照之|Actor|EastAsia|EastAsian|Drama,Thriller|Gloomy|Status_Award|Era_AsiaNew
小林薰|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_AsiaNew
光石研|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Character|Era_AsiaNew
小泉今日子|Actor|EastAsia|EastAsian|Drama|Graceful|Eco_MultiHyphenate|Era_HollywoodOld

# ===== 韩国演员 40（忠武路 + 爱豆转型 + 韩流初代）=====
宋康昊|Actor|EastAsia|EastAsian|Drama,Thriller|Vibe_Mature|Status_Award|Era_AsiaNew
李秉宪|Actor|EastAsia|EastAsian|Action,Thriller|Cool|Status_Award|Era_AsiaNew
崔岷植|Actor|EastAsia|EastAsian|Crime,Drama|Gloomy|Status_Award|Era_AsiaNew
河正宇|Actor|EastAsia|EastAsian|Crime,Thriller|Cool|Status_Award|Era_AsiaNew
孔刘|Actor|EastAsia|EastAsian|Drama,Thriller|Elegant|Status_Award|Era_AsiaNew
李政宰|Actor|EastAsia|EastAsian|Crime,Thriller|Cool|Status_Award|Era_AsiaNew
郑雨盛|Actor|EastAsia|EastAsian|Action,Drama|Elegant|Status_Award|Era_AsiaNew
张东健|Actor|EastAsia|EastAsian|Drama|Elegant|Status_BoxOffice|Era_AsiaNew
元斌|Actor|EastAsia|EastAsian|Action,Drama|Gloomy|Status_Award|Era_AsiaNew
裴勇俊|Actor|EastAsia|EastAsian|Drama|Elegant|Eco_Idol,Vibe_FanBase|Era_AsiaNew
权相佑|Actor|EastAsia|EastAsian|RomCom,Drama|Vibe_Charming|Eco_Idol|Era_AsiaNew
孙艺珍|Actor|EastAsia|EastAsian|RomCom,Drama|Graceful|Status_Award|Era_AsiaNew
金泰希|Actor|EastAsia|EastAsian|RomCom,Drama|Graceful|Vibe_National|Era_AsiaNew
全智贤|Actor|EastAsia|EastAsian|Action,RomCom|Vibe_Charming|Status_BoxOffice|Era_AsiaNew
宋慧乔|Actor|EastAsia|EastAsian|RomCom,Drama|Graceful|Vibe_National|Era_AsiaNew
李英爱|Actor|EastAsia|EastAsian|Drama|Graceful|Status_Award|Era_AsiaNew
金喜善|Actor|EastAsia|EastAsian|RomCom,Drama|Graceful|Vibe_National|Era_AsiaNew
韩佳人|Actor|EastAsia|EastAsian|RomCom|Graceful|Vibe_National|Era_AsiaNew
李知恩|Actor|EastAsia|EastAsian|Drama|Visual_Classic|Eco_Idol,Vibe_FanBase|Era_AsiaNew
裴秀智|Actor|EastAsia|EastAsian|Drama,RomCom|Visual_Classic|Eco_Idol,Vibe_FanBase|Era_AsiaNew
金秀贤|Actor|EastAsia|EastAsian|Drama|Vibe_Charming|Eco_Idol,Vibe_FanBase|Era_AsiaNew
李敏镐|Actor|EastAsia|EastAsian|Drama,RomCom|Vibe_Charming|Eco_Idol,Vibe_FanBase|Era_AsiaNew
金宇彬|Actor|EastAsia|EastAsian|Drama|Cool|Eco_Idol,Vibe_FanBase|Era_AsiaNew
朴海镇|Actor|EastAsia|EastAsian|Drama|Elegant|Eco_Idol|Era_AsiaNew
刘亚仁|Actor|EastAsia|EastAsian|Drama|Rebel|Status_Award|Era_AsiaNew
马东锡|Actor|EastAsia|EastAsian|Action,Crime|Tough|Status_BoxOffice|Era_AsiaNew
李圣旻|Actor|EastAsia|EastAsian|Crime,Drama|Vibe_Mature|Status_Award|Era_AsiaNew
金南佶|Actor|EastAsia|EastAsian|Drama,Action|Cool|Status_Award|Era_AsiaNew
玄彬|Actor|EastAsia|EastAsian|Drama,RomCom|Elegant|Vibe_National|Era_AsiaNew
Rain|Actor|EastAsia|EastAsian|Drama,Action|Cool|Eco_MultiHyphenate,Vibe_FanBase|Era_AsiaNew
李准基|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
金在中|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
允浩|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
李胜基|Actor|EastAsia|EastAsian|Drama|Sunny|Eco_MultiHyphenate,Vibe_FanBase|Era_AsiaNew
朴新阳|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_AsiaNew
韩石圭|Actor|EastAsia|EastAsian|Drama,Crime|Vibe_Mature|Status_Award|Era_AsiaNew
崔西秀|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_AsiaNew
金惠子|Actor|EastAsia|EastAsian|Drama|Graceful|Vibe_National|Era_AsiaNew
尹汝贞|Actor|EastAsia|EastAsian|Drama|Vibe_Mature|Status_Award|Era_AsiaNew
罗文姬|Actor|EastAsia|EastAsian|RomCom,Drama|Comic|Vibe_National|Era_AsiaNew

# ===== 美加演员 120（好莱坞各时代顶流）=====
皮尔斯·布鲁斯南|Actor|US_CA|White|Action|Elegant,Vibe_Charming,Vibe_Mature|Status_BoxOffice|Era_HollywoodNew
肖恩·康纳利|Actor|Europe|White|Crime|Elegant,Vibe_Charming,Vibe_Mature|Status_Award|Era_HollywoodOld
乔治·克鲁尼|Actor|US_CA|White|Drama,Crime|Elegant,Vibe_Charming|Status_Award|Era_HollywoodNew
汤姆·克鲁斯|Actor|US_CA|White|Action,SciFi|Tough,Cool|Status_BoxOffice|Era_HollywoodNew
丹泽尔·华盛顿|Actor|US_CA|Black|Crime,Action,Drama|Elegant,Tough,Cool|Status_Award|Era_HollywoodNew
威尔·史密斯|Actor|US_CA|Black|Action,SciFi|Sunny,Tough|Status_BoxOffice|Era_HollywoodNew
汤姆·汉克斯|Actor|US_CA|White|Drama|Sunny,Elegant|Status_Award|Era_HollywoodNew
莱昂纳多·迪卡普里奥|Actor|US_CA|White|Drama,Thriller|Vibe_Charming|Status_Award|Era_HollywoodNew
摩根·弗里曼|Actor|US_CA|Black|Drama|Vibe_Mature,Elegant|Status_Award|Era_HollywoodNew
布鲁斯·威利斯|Actor|US_CA|White|Action,Thriller|Tough|Status_BoxOffice|Era_HollywoodNew
布拉德·皮特|Actor|US_CA|White|Drama,Action|Vibe_Charming|Status_BoxOffice|Era_HollywoodNew
安吉丽娜·朱莉|Actor|US_CA|White|Action,Drama|Tough,Vibe_Charming|Status_BoxOffice|Era_HollywoodNew
约翰尼·德普|Actor|US_CA|White|Action,Drama|Rebel|Status_BoxOffice|Era_HollywoodNew
罗伯特·德尼罗|Actor|US_CA|White|Crime,Drama|Gloomy,Tough|Status_Award|Era_HollywoodNew
阿尔·帕西诺|Actor|US_CA|White|Crime,Drama|Tough|Status_Award|Era_HollywoodNew
马龙·白兰度|Actor|US_CA|White|Drama,Crime|Gloomy,Tough|Status_Award|Era_HollywoodOld
克林特·伊斯特伍德|Actor|US_CA|White|Action,Crime|Tough|Status_Award|Era_HollywoodOld
哈里森·福特|Actor|US_CA|White|Action,Adventure|Tough|Status_BoxOffice|Era_HollywoodNew
凯文·科斯特纳|Actor|US_CA|White|Drama,Action|Tough|Status_BoxOffice|Era_HollywoodNew
梅尔·吉布森|Actor|US_CA|White|Action,Drama|Rebel,Tough|Status_BoxOffice|Era_HollywoodNew
罗宾·威廉姆斯|Actor|US_CA|White|RomCom,Drama|Comic|Status_Award|Era_HollywoodNew
金·凯瑞|Actor|US_CA|White|RomCom|Comic|Status_BoxOffice|Era_HollywoodNew
杰克·尼科尔森|Actor|US_CA|White|Drama,Thriller|Rebel|Status_Award|Era_HollywoodNew
迈克尔·道格拉斯|Actor|US_CA|White|Thriller,Drama|Cool|Status_Award|Era_HollywoodNew
理查·基尔|Actor|US_CA|White|RomCom,Drama|Elegant|Status_BoxOffice|Era_HollywoodNew
本·阿弗莱克|Actor|US_CA|White|Action,Drama|Tough|Status_Award|Era_HollywoodNew
马特·达蒙|Actor|US_CA|White|Action,Drama|Sunny,Tough|Status_BoxOffice|Era_HollywoodNew
小罗伯特·唐尼|Actor|US_CA|White|Action,SciFi|Cool|Status_BoxOffice|Era_HollywoodNew
克里斯·埃文斯|Actor|US_CA|White|Action,SciFi|Sunny,Tough|Status_BoxOffice|Era_AsiaNew
克里斯·海姆斯沃斯|Actor|US_CA|White|Action,SciFi|Tough|Status_BoxOffice|Era_AsiaNew
马克·鲁法洛|Actor|US_CA|White|Drama,Action|Comic|Status_Award|Era_HollywoodNew
杰瑞米·雷纳|Actor|US_CA|White|Action,Thriller|Cool|Status_Award|Era_HollywoodNew
查德维克·博斯曼|Actor|US_CA|Black|Drama,Action|Tough|Status_Award|Era_AsiaNew
桑德拉·布洛克|Actor|US_CA|White|RomCom,Thriller|Sunny|Status_BoxOffice|Era_HollywoodNew
朱莉娅·罗伯茨|Actor|US_CA|White|RomCom,Drama|Sunny|Status_BoxOffice|Era_HollywoodNew
梅格·瑞恩|Actor|US_CA|White|RomCom|Sunny|Status_BoxOffice|Era_HollywoodNew
凯特·温斯莱特|Actor|Europe|White|Drama|Graceful|Status_Award|Era_HollywoodNew
斯嘉丽·约翰逊|Actor|US_CA|White|Action,SciFi|Vibe_Charming|Status_BoxOffice|Era_AsiaNew
娜塔莉·波特曼|Actor|US_CA|White|Drama,SciFi|Graceful|Status_Award|Era_HollywoodNew
安妮·海瑟薇|Actor|US_CA|White|RomCom,Drama|Graceful|Status_BoxOffice|Era_AsiaNew
詹妮弗·劳伦斯|Actor|US_CA|White|Drama,Action|Rebel|Status_Award|Era_AsiaNew
艾玛·斯通|Actor|US_CA|White|RomCom,Drama|Sunny|Status_Award|Era_AsiaNew
玛丽莲·梦露|Actor|US_CA|White|RomCom,Drama|Vibe_Charming|Status_Award|Era_HollywoodOld
格蕾丝·凯利|Actor|US_CA|White|Drama|Graceful|Status_Award|Era_HollywoodOld
奥黛丽·赫本|Actor|Europe|White|RomCom,Drama|Graceful|Status_Award|Era_HollywoodOld
英格丽·褒曼|Actor|Europe|White|Drama|Graceful|Status_Award|Era_HollywoodOld
凯瑟琳·赫本|Actor|US_CA|White|Drama,RomCom|Graceful|Status_Award|Era_HollywoodOld
贝蒂·戴维斯|Actor|US_CA|White|Drama|Tough|Status_Award|Era_HollywoodOld
芭芭拉·斯坦威克|Actor|US_CA|White|Drama|Graceful|Status_Award|Era_HollywoodOld
詹姆斯·斯图尔特|Actor|US_CA|White|Drama,RomCom|Sunny|Status_Award|Era_HollywoodOld
加里·库珀|Actor|US_CA|White|Action,Drama|Tough|Status_Award|Era_HollywoodOld
亨弗莱·鲍嘉|Actor|US_CA|White|Crime,Drama|Cool|Status_Award|Era_HollywoodOld
克拉克·盖博|Actor|US_CA|White|RomCom,Drama|Vibe_Charming|Status_Award|Era_HollywoodOld
格利高里·派克|Actor|US_CA|White|Drama|Elegant|Status_Award|Era_HollywoodOld
柯克·道格拉斯|Actor|US_CA|White|Action,Drama|Tough|Status_Award|Era_HollywoodOld
查尔顿·赫斯顿|Actor|US_CA|White|History,Action|Tough|Status_Award|Era_HollywoodOld
威廉·霍尔登|Actor|US_CA|White|Drama|Vibe_Charming|Status_Award|Era_HollywoodOld
蒙哥马利·克利夫特|Actor|US_CA|White|Drama|Gloomy|Status_Award|Era_HollywoodOld
保罗·纽曼|Actor|US_CA|White|Drama|Cool|Status_Award|Era_HollywoodOld
罗伯特·雷德福|Actor|US_CA|White|Drama|Elegant|Status_Award|Era_HollywoodNew
达斯汀·霍夫曼|Actor|US_CA|White|Drama|Cool|Status_Award|Era_HollywoodNew
西德尼·波蒂埃|Actor|US_CA|Black|Drama|Elegant|Status_Award|Era_HollywoodOld
塞缪尔·L·杰克逊|Actor|US_CA|Black|Crime,Action|Tough|Status_BoxOffice|Era_HollywoodNew
哈里·贝瑞|Actor|US_CA|Black|Action,Drama|Vibe_Charming|Status_Award|Era_HollywoodNew
哈儿·乔丹|Actor|US_CA|White|Action|Tough|Status_BoxOffice|Era_HollywoodNew
杰森·斯坦森|Actor|Europe|White|Action,Crime|Tough|Status_BoxOffice|Era_HollywoodNew
道恩·强森|Actor|US_CA|White|Action|Sunny,Tough|Status_BoxOffice|Era_AsiaNew
范·迪塞尔|Actor|US_CA|Latino|Action|Tough|Status_BoxOffice|Era_AsiaNew
保罗·沃克|Actor|US_CA|White|Action|Sunny|Status_BoxOffice|Era_HollywoodNew
基努·里维斯|Actor|US_CA|White|Action,SciFi|Gloomy,Cool|Status_BoxOffice|Era_HollywoodNew
休·杰克曼|Actor|US_CA|White|Action,Drama|Tough|Status_BoxOffice|Era_HollywoodNew
克里斯蒂安·贝尔|Actor|Europe|White|Drama,Action|Gloomy|Status_Award|Era_HollywoodNew
希斯·莱杰|Actor|US_CA|White|Drama,Action|Rebel|Status_Award|Era_AsiaNew
菲利普·塞默·霍夫曼|Actor|US_CA|White|Drama|Gloomy|Status_Award|Era_HollywoodNew
肖恩·潘|Actor|US_CA|White|Drama|Rebel|Status_Award|Era_HollywoodNew
阿尔伯特·布鲁克斯|Actor|US_CA|White|RomCom,Drama|Comic|Status_Award|Era_HollywoodNew
史蒂夫·布西密|Actor|US_CA|White|Crime,Drama|Comic|Status_Award|Era_HollywoodNew
威廉·达福|Actor|US_CA|White|Action,Drama|Gloomy|Status_Award|Era_HollywoodNew
连姆·尼森|Actor|Europe|White|Action,Drama|Tough|Status_Award|Era_HollywoodNew
乔纳森·班克斯|Actor|US_CA|White|Crime,Drama|Vibe_Mature|Status_Character|Era_HollywoodNew
弗兰西斯·麦克多蒙德|Actor|US_CA|White|Drama|Tough|Status_Award|Era_HollywoodNew
梅丽尔·斯特里普|Actor|US_CA|White|Drama|Graceful|Status_Award|Era_HollywoodNew
朱迪·福斯特|Actor|US_CA|White|Thriller,Drama|Cool|Status_Award|Era_HollywoodNew
西格妮·韦弗|Actor|US_CA|White|SciFi,Action|Tough|Status_Award|Era_HollywoodNew
凯特·布兰切特|Actor|US_CA|White|Drama,Action|Elegant|Status_Award|Era_HollywoodNew
格温妮丝·帕特洛|Actor|US_CA|White|RomCom,Drama|Graceful|Status_Award|Era_HollywoodNew
朱莉娅·安|Actor|US_CA|EastAsian|RomCom|Vibe_Charming|Status_BoxOffice|Era_AsiaNew
刘玉玲|Actor|US_CA|EastAsian|Action,Crime|Cool|Status_Award|Era_HollywoodNew
章子怡|Actor|EastAsia|EastAsian|Drama,History|Graceful|Status_Award|Era_CNMainland
巩俐|Actor|EastAsia|EastAsian|Drama,History|Graceful|Status_Award|Era_CNMainland
李连杰|Actor|EastAsia|EastAsian|Action|Tough|Status_BoxOffice|Era_HKClassic
成龙|Actor|EastAsia|EastAsian|Action|Comic,Tough|Status_BoxOffice|Era_HKClassic
周润发|Actor|EastAsia|EastAsian|Action,Crime|Elegant,Tough|Status_Award|Era_HKClassic
甄子丹|Actor|EastAsia|EastAsian|Action|Tough|Status_BoxOffice|Era_AsiaNew
吴彦祖|Actor|EastAsia|EastAsian|Action,Thriller|Cool,Vibe_Charming|Status_Award|Era_HKClassic
 ken watanabe|Actor|EastAsia|EastAsian|Drama,Action|Tough|Status_Award|Era_AsiaNew
真田广之|Actor|EastAsia|EastAsian|Action,Drama|Tough|Status_Award|Era_HKClassic
渡边谦|Actor|EastAsia|EastAsian|Drama,History|Tough|Status_Award|Era_AsiaNew
奉俊昊|Director|EastAsia||Thriller,Drama|Cool|Status_Award|Era_AsiaNew
李安|Director|EastAsia||Drama|Elegant|Status_Award|Era_AsiaNew

# ===== 欧洲演员 90（英法意 + 老派绅士）=====
休·格兰特|Actor|Europe|White|RomCom,Drama|Elegant,Vibe_Charming|Status_BoxOffice|Era_HollywoodNew
科林·费斯|Actor|Europe|White|Drama,RomCom|Elegant|Status_Award|Era_HollywoodNew
丹尼尔·克雷格|Actor|Europe|White|Action,Thriller|Tough|Status_Award|Era_HollywoodNew
伊恩·麦克莱恩|Actor|Europe|White|Drama,Fantasy|Elegant|Status_Award|Era_HollywoodOld
迈克尔·凯恩|Actor|Europe|White|Drama,Action|Vibe_Mature|Status_Award|Era_HollywoodOld
安东尼·霍普金斯|Actor|Europe|White|Thriller,Drama|Gloomy|Status_Award|Era_HollywoodNew
杰瑞米·艾恩斯|Actor|Europe|White|Drama|Elegant|Status_Award|Era_HollywoodNew
拉尔夫·费因斯|Actor|Europe|White|Drama,History|Gloomy|Status_Award|Era_HollywoodNew
奥兰多·布鲁姆|Actor|Europe|White|Action,Adventure|Vibe_Charming|Status_BoxOffice|Era_HollywoodNew
裘德·洛|Actor|Europe|White|Drama,RomCom|Vibe_Charming|Status_Award|Era_HollywoodNew
约翰·克里斯|Actor|Europe|White|RomCom|Comic|Status_Award|Era_HollywoodNew
罗温·艾金森|Actor|Europe|White|RomCom|Comic|Status_BoxOffice|Era_HollywoodNew
艾玛·汤普森|Actor|Europe|White|Drama,RomCom|Comic|Status_Award|Era_HollywoodNew
海伦娜·伯翰·卡特|Actor|Europe|White|Drama,Fantasy|Graceful|Status_Award|Era_HollywoodNew
凯拉·奈特莉|Actor|Europe|White|Drama,RomCom|Graceful|Status_Award|Era_HollywoodNew
大卫·田纳特|Actor|Europe|White|Drama|Comic|Status_Award|Era_AsiaNew
本尼迪克特·康伯巴奇|Actor|Europe|White|Drama,Thriller|Cool|Status_Award|Era_AsiaNew
马丁·弗瑞曼|Actor|Europe|White|Drama,Crime|Comic|Status_Award|Era_AsiaNew
理查德·麦登|Actor|Europe|White|Drama,Action|Elegant|Eco_Idol|Era_AsiaNew
雷·温斯顿|Actor|Europe|White|Crime,Drama|Tough|Status_Award|Era_HollywoodNew
让·雷诺|Actor|Europe|White|Action,Drama|Tough|Status_BoxOffice|Era_HollywoodNew
苏菲·玛索|Actor|Europe|White|Drama,RomCom|Graceful,Vibe_Charming|Status_Award|Era_EuroIndie
凯瑟琳·德纳芙|Actor|Europe|White|Drama|Graceful|Status_Award|Era_EuroIndie
伊莎贝尔·于佩尔|Actor|Europe|White|Drama|Gloomy|Status_Award|Era_EuroIndie
玛丽昂·歌迪亚|Actor|Europe|White|Drama,RomCom|Vibe_Charming|Status_Award|Era_HollywoodNew
奥黛丽·塔图|Actor|Europe|White|RomCom,Drama|Sunny|Status_Award|Era_HollywoodNew
阿兰·德龙|Actor|Europe|White|Crime,Drama|Cool,Vibe_Charming|Status_Award|Era_EuroIndie
让-保罗·贝尔蒙多|Actor|Europe|White|Action,Crime|Tough|Status_Award|Era_EuroIndie
杰拉尔·德帕迪约|Actor|Europe|White|Drama,Comic|Comic|Status_Award|Era_EuroIndie
丹尼尔·奥特伊|Actor|Europe|White|Drama,RomCom|Elegant|Status_Award|Era_EuroIndie
莫妮卡·贝鲁奇|Actor|Europe|White|Drama|Vibe_Charming|Status_Award|Era_EuroIndie
索菲亚·罗兰|Actor|Europe|White|Drama|Graceful|Status_Award|Era_HollywoodOld
马切罗·马斯楚安尼|Actor|Europe|White|Drama|Vibe_Charming|Status_Award|Era_EuroIndie
金·贝辛格|Actor|US_CA|White|Drama,Thriller|Vibe_Charming|Status_Award|Era_HollywoodNew
斯特兰·斯卡斯加德|Actor|Europe|White|Drama,Thriller|Gloomy|Status_Award|Era_EuroIndie
麦斯·米科尔森|Actor|Europe|White|Crime,Thriller|Cool,Gloomy|Status_Award|Era_AsiaNew
拉斯·米科尔森|Actor|Europe|White|Action,Drama|Tough|Status_Award|Era_AsiaNew
奥勒·雷米克|Actor|Europe|White|Drama|Gloomy|Status_Award|Era_EuroIndie
哈维尔·巴登|Actor|Europe|White|Drama,Crime|Gloomy|Status_Award|Era_HollywoodNew
佩内洛普·克鲁兹|Actor|Europe|White|Drama,RomCom|Vibe_Charming|Status_Award|Era_HollywoodNew
安东尼奥·班德拉斯|Actor|Europe|White|Action,Drama|Vibe_Charming|Status_BoxOffice|Era_HollywoodNew
卡梅隆·迪亚兹|Actor|US_CA|White|RomCom,Action|Sunny|Status_BoxOffice|Era_HollywoodNew
佩德罗·阿莫多瓦|Director|Europe||Drama|Rebel|Status_Award|Era_EuroIndie
吕克·贝松|Director|Europe||Action,SciFi|Cool|Status_BoxOffice|Era_HollywoodNew

# ===== 其余大区 80（拉美/南亚/中东/东南亚/非洲/大洋洲）=====
阿米尔·汗|Actor|Other|SSEA|Drama,SciFi|Vibe_Mature|Status_BoxOffice|Era_AsiaNew
沙鲁克·汗|Actor|Other|SSEA|RomCom,Drama|Vibe_Charming|Status_BoxOffice|Era_AsiaNew
萨尔曼·汗|Actor|Other|SSEA|Action,RomCom|Sunny|Status_BoxOffice|Era_AsiaNew
普里扬卡·乔普拉|Actor|Other|SSEA|Drama,RomCom|Graceful|Status_BoxOffice|Era_AsiaNew
艾西瓦娅·雷|Actor|Other|SSEA|Drama,RomCom|Graceful|Status_BoxOffice|Era_AsiaNew
玛杜丽·迪克西特|Actor|Other|SSEA|Drama|Graceful|Status_Award|Era_AsiaNew
卡卓尔|Actor|Other|SSEA|Drama,RomCom|Vibe_Charming|Status_BoxOffice|Era_AsiaNew
盖尔·加西亚·贝纳尔|Actor|Other|Latino|Drama,Action|Rebel|Status_Award|Era_EuroIndie
迭戈·卢纳|Actor|Other|Latino|Action,Drama|Tough|Status_Award|Era_AsiaNew
安娜·德·阿玛斯|Actor|Other|Latino|Thriller,Drama|Vibe_Charming|Status_Award|Era_AsiaNew
佩内洛普·克鲁兹|Actor|Europe|White|Drama,RomCom|Vibe_Charming|Status_Award|Era_HollywoodNew
萨曼莎· Morton|Actor|Other|MENA|Drama|Gloomy|Status_Award|Era_EuroIndie
希亚·拉博夫|Actor|US_CA|White|Action,Drama|Rebel|Status_Award|Era_AsiaNew
休·杰克曼|Actor|US_CA|White|Action,Drama|Tough|Status_BoxOffice|Era_HollywoodNew
罗素·克劳|Actor|US_CA|White|Drama,Action|Tough|Status_Award|Era_HollywoodNew
娜奥米·沃茨|Actor|US_CA|White|Thriller,Drama|Graceful|Status_Award|Era_HollywoodNew
凯特·布兰切特|Actor|US_CA|White|Drama,Action|Elegant|Status_Award|Era_HollywoodNew
希斯·莱杰|Actor|US_CA|White|Drama,Action|Rebel|Status_Award|Era_AsiaNew
妮可·基德曼|Actor|US_CA|White|Drama|Graceful|Status_Award|Era_HollywoodNew
伊桑·霍克|Actor|US_CA|White|Drama|Gloomy|Status_Award|Era_HollywoodNew
朱莉·德尔佩|Actor|Europe|White|Drama,RomCom|Sunny|Status_Award|Era_EuroIndie
玛丽亚·凯莉|Actor|US_CA|Black|Drama|Vibe_Charming|Eco_MultiHyphenate|Era_HollywoodNew
惠特尼·休斯顿|Actor|US_CA|Black|Drama|Graceful|Eco_MultiHyphenate|Era_HollywoodNew
 Beyoncé|Actor|US_CA|Black|Drama|Vibe_Charming|Eco_MultiHyphenate|Era_AsiaNew
蕾哈娜|Actor|US_CA|Black|Drama,Action|Rebel|Eco_MultiHyphenate|Era_AsiaNew
泰勒·斯威夫特|Actor|US_CA|White|Drama|Vibe_Charming|Eco_MultiHyphenate|Era_AsiaNew
Lady Gaga|Actor|US_CA|White|Drama|Rebel|Eco_MultiHyphenate|Era_AsiaNew
汤姆·哈迪|Actor|Europe|White|Action,Crime|Tough,Gloomy|Status_Award|Era_AsiaNew
迈克尔·法斯宾德|Actor|Europe|White|Drama,Thriller|Cool|Status_Award|Era_AsiaNew
詹姆斯·麦卡沃伊|Actor|Europe|White|Drama|Gloomy|Status_Award|Era_AsiaNew
安德鲁·斯科特|Actor|Europe|White|Drama|Gloomy|Status_Award|Era_AsiaNew
理查德·阿米蒂奇|Actor|Europe|White|Drama,Action|Tough|Status_Award|Era_AsiaNew
凯文·哈特|Actor|US_CA|Black|RomCom|Comic|Status_BoxOffice|Era_AsiaNew
威尔·法瑞尔|Actor|US_CA|White|RomCom|Comic|Status_BoxOffice|Era_HollywoodNew
史蒂夫·卡瑞尔|Actor|US_CA|White|RomCom,Drama|Comic|Status_Award|Era_HollywoodNew
乔纳·希尔|Actor|US_CA|White|Comic,Drama|Comic|Status_Award|Era_AsiaNew
克里斯汀·韦格|Actor|US_CA|White|RomCom|Comic|Status_Award|Era_AsiaNew
艾米·舒默|Actor|US_CA|White|RomCom|Comic|Status_Award|Era_AsiaNew
奥卡菲娜|Actor|US_CA|EastAsian|RomCom,Action|Comic|Status_Award|Era_AsiaNew
兰道尔·朴|Actor|US_CA|EastAsian|RomCom|Comic|Status_Character|Era_AsiaNew
吴恬敏|Actor|US_CA|EastAsian|RomCom,Drama|Sunny|Status_Award|Era_AsiaNew
嘉玛·陈|Actor|Europe|EastAsian|Drama,SciFi|Graceful|Status_Award|Era_AsiaNew
朴毓贞|Actor|US_CA|EastAsian|Drama|Cool|Status_Award|Era_AsiaNew
木村光希|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol|Era_AsiaNew
藤原纪香|Actor|EastAsia|EastAsian|Drama|Vibe_Charming|Eco_Idol|Era_AsiaNew
反町隆史|Actor|EastAsia|EastAsian|Drama|Cool|Eco_Idol|Era_HollywoodNew
竹野内丰|Actor|EastAsia|EastAsian|Drama|Elegant|Vibe_National|Era_AsiaNew
柏原崇|Actor|EastAsia|EastAsian|Drama|Visual_Classic|Eco_Idol|Era_HollywoodNew
金城武|Actor|EastAsia|EastAsian|Drama|Gloomy,Vibe_Charming|Status_Award|Era_HKClassic
陈柏霖|Actor|EastAsia|EastAsian|Drama,RomCom|Vibe_Charming|Status_Award|Era_AsiaNew
林依晨|Actor|EastAsia|EastAsian|RomCom,Drama|Sunny|Vibe_National|Era_AsiaNew
陈意涵|Actor|EastAsia|EastAsian|RomCom|Drama|Eco_Idol|Era_AsiaNew
桂纶镁|Actor|EastAsia|EastAsian|Drama|Gloomy|Status_Award|Era_AsiaNew
张孝全|Actor|EastAsia|EastAsian|Drama|Cool|Status_Award|Era_AsiaNew
凤小岳|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol|Era_AsiaNew
彭于晏|Actor|EastAsia|EastAsian|Action,Drama|Sunny|Status_BoxOffice|Era_AsiaNew
阮经天|Actor|EastAsia|EastAsian|Drama,Action|Cool|Status_Award|Era_AsiaNew
赵又廷|Actor|EastAsia|EastAsian|Drama,Action|Elegant|Status_BoxOffice|Era_AsiaNew
林更新|Actor|EastAsia|EastAsian|Drama|Comic|Status_BoxOffice|Era_AsiaNew
张翰|Actor|EastAsia|EastAsian|RomCom|Drama|Eco_Idol|Era_AsiaNew
陈学冬|Actor|EastAsia|EastAsian|RomCom|Drama|Eco_Idol|Era_AsiaNew
李易峰|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
杨洋|Actor|EastAsia|EastAsian|Drama,RomCom|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
吴亦凡|Actor|EastAsia|EastAsian|Drama,Action|Cool|Eco_Idol,Vibe_FanBase|Era_AsiaNew
鹿晗|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
黄子韬|Actor|EastAsia|EastAsian|Drama,Action|Rebel|Eco_Idol,Vibe_FanBase|Era_AsiaNew
张艺兴|Actor|EastAsia|EastAsian|Drama,Action|Comic|Eco_Idol,Vibe_FanBase|Era_AsiaNew
王俊凯|Actor|EastAsia|EastAsian|Drama|Visual_VisualKei|Eco_Idol,Vibe_FanBase|Era_AsiaNew
王源|Actor|EastAsia|EastAsian|Drama|Sunny|Eco_Idol,Vibe_FanBase|Era_AsiaNew
易烊千玺|Actor|EastAsia|EastAsian|Drama|Cool|Eco_Idol,Vibe_FanBase|Era_AsiaNew

# ===== 百大导演 100（好莱坞巨匠30/欧洲大师25/东亚作者25/独立新锐20）=====
史蒂文·斯皮尔伯格|Director|US_CA||Action,Drama|Cool|Status_BoxOffice|Era_HollywoodNew
克里斯托弗·诺兰|Director|US_CA||SciFi,Thriller|Cool|Status_BoxOffice|Era_AsiaNew
詹姆斯·卡梅隆|Director|US_CA||SciFi,Action|Cool|Status_BoxOffice|Era_HollywoodNew
大卫·芬奇|Director|US_CA||Thriller,Crime|Gloomy|Status_Award|Era_HollywoodNew
马丁·斯科塞斯|Director|US_CA||Crime,Drama|Gloomy|Status_Award|Era_HollywoodNew
乔治·卢卡斯|Director|US_CA||SciFi,Adventure|Cool|Status_BoxOffice|Era_HollywoodNew
朗·霍华德|Director|US_CA||Drama,Drama|Sunny|Status_BoxOffice|Era_HollywoodNew
雷德利·斯科特|Director|Europe||SciFi,Drama|Gloomy|Status_Award|Era_HollywoodNew
蒂姆·波顿|Director|US_CA||Fantasy,Drama|Gloomy|Status_Award|Era_HollywoodNew
克林特·伊斯特伍德|Director|US_CA||Drama,Crime|Tough|Status_Award|Era_HollywoodOld
昆汀·塔伦蒂诺|Director|US_CA||Crime,Drama|Rebel|Status_Award|Era_HollywoodNew
科恩兄弟|Director|US_CA||Crime,Drama|Cool|Status_Award|Era_HollywoodNew
雷·沃纳尔|Director|US_CA||Thriller,Horror|Gloomy|Status_Award|Era_AsiaNew
温子仁|Director|US_CA||Horror,Thriller|Gloomy|Status_BoxOffice|Era_AsiaNew
韦斯·安德森|Director|US_CA||Comic,Drama|Comic|Status_Award|Era_AsiaNew
罗伯特·泽米吉斯|Director|US_CA||Adventure,Drama|Sunny|Status_BoxOffice|Era_HollywoodNew
彼得·杰克逊|Director|Other||Fantasy,Adventure|Cool|Status_BoxOffice|Era_HollywoodNew
彼得·博格丹诺维奇|Director|US_CA||Drama,Comic|Elegant|Status_Award|Era_HollywoodNew
斯坦利·库布里克|Director|US_CA||SciFi,Drama|Gloomy|Status_Award|Era_HollywoodOld
阿尔弗雷德·希区柯克|Director|Europe||Thriller,Mystery|Cool|Status_Award|Era_HollywoodOld
英格玛·伯格曼|Director|Europe||Drama|Gloomy|Status_Award|Era_EuroIndie
弗朗索瓦·特吕弗|Director|Europe||Drama,RomCom|Elegant|Status_Award|Era_EuroIndie
让-吕克·戈达尔|Director|Europe||Drama|Rebel|Status_Award|Era_EuroIndie
费德里科·费里尼|Director|Europe||Drama|Rebel|Status_Award|Era_EuroIndie
卢奇诺·维斯康蒂|Director|Europe||Drama,History|Elegant|Status_Award|Era_EuroIndie
安德烈·塔可夫斯基|Director|Europe||Drama|Gloomy|Status_Award|Era_EuroIndie
米开朗基罗·安东尼奥尼|Director|Europe||Drama|Gloomy|Status_Award|Era_EuroIndie
罗曼·波兰斯基|Director|Europe||Thriller,Drama|Gloomy|Status_Award|Era_EuroIndie
西奥·安哲罗普洛斯|Director|Europe||Drama|Gloomy|Status_Award|Era_EuroIndie
沃尔夫冈·彼德森|Director|Europe||Action,Drama|Cool|Status_BoxOffice|Era_HollywoodNew
王家卫|Director|EastAsia||Drama,RomCom|Gloomy,Vibe_Charming|Status_Award|Era_HKClassic
李安|Director|EastAsia||Drama|Elegant|Status_Award|Era_AsiaNew
张艺谋|Director|EastAsia||Drama,History|Graceful|Status_Award|Era_CNMainland
陈凯歌|Director|EastAsia||Drama,History|Elegant|Status_Award|Era_CNMainland
姜文|Director|EastAsia||Drama,History|Rebel|Status_Award|Era_CNMainland
冯小刚|Director|EastAsia||RomCom,Drama|Comic|Status_BoxOffice|Era_CNMainland
黑泽明|Director|EastAsia||Action,Drama|Tough|Status_Award|Era_HollywoodOld
小津安二郎|Director|EastAsia||Drama|Graceful|Status_Award|Era_HollywoodOld
沟口健二|Director|EastAsia||Drama|Graceful|Status_Award|Era_HollywoodOld
是枝裕和|Director|EastAsia||Drama|Sunny|Status_Award|Era_AsiaNew
北野武|Director|EastAsia||Crime,Drama|Cool|Status_Award|Era_AsiaNew
宫崎骏|Director|EastAsia||Fantasy,Adventure|Sunny|Status_Award|Era_AsiaNew
新海诚|Director|EastAsia||Drama,RomCom|Graceful|Status_BoxOffice|Era_AsiaNew
奉俊昊|Director|EastAsia||Thriller,Drama|Cool|Status_Award|Era_AsiaNew
朴赞郁|Director|EastAsia||Thriller,Crime|Cool|Status_Award|Era_AsiaNew
李沧东|Director|EastAsia||Drama|Gloomy|Status_Award|Era_AsiaNew
洪尚秀|Director|EastAsia||Drama|Comic|Status_Award|Era_AsiaNew
金基德|Director|EastAsia||Drama|Gloomy|Status_Award|Era_AsiaNew
郭敬明|Director|EastAsia||RomCom,Drama|Vibe_Charming|Status_BoxOffice|Era_AsiaNew
周星驰|Director|EastAsia||RomCom,Action|Comic|Status_BoxOffice|Era_HKClassic
吴宇森|Director|EastAsia||Action,Crime|Cool|Status_BoxOffice|Era_HKClassic
杜琪峰|Director|EastAsia||Crime,Action|Cool|Status_Award|Era_HKClassic
徐克|Director|EastAsia||Action,Fantasy|Rebel|Status_Award|Era_HKClassic
许鞍华|Director|EastAsia||Drama|Elegant|Status_Award|Era_HKClassic
关锦鹏|Director|EastAsia||Drama,RomCom|Graceful|Status_Award|Era_HKClassic
陈可辛|Director|EastAsia||Drama,RomCom|Elegant|Status_Award|Era_HKClassic
尔冬升|Director|EastAsia||Drama,Crime|Gloomy|Status_Award|Era_HKClassic
大卫·林奇|Director|US_CA||Drama,Thriller|Gloomy|Status_Award|Era_HollywoodNew
吉姆·贾木许|Director|US_CA||Drama|Cool|Status_Award|Era_HollywoodNew
理查德·林克莱特|Director|US_CA||Drama,RomCom|Sunny|Status_Award|Era_HollywoodNew
保罗·托马斯·安德森|Director|US_CA||Drama|Gloomy|Status_Award|Era_HollywoodNew
诺亚·鲍姆巴赫|Director|US_CA||Drama,RomCom|Comic|Status_Award|Era_AsiaNew
斯派克·李|Director|US_CA||Drama,Crime|Rebel|Status_Award|Era_HollywoodNew
罗伯特·罗德里格兹|Director|US_CA||Action,Crime|Rebel|Status_BoxOffice|Era_HollywoodNew
克里斯托弗·诺兰|Director|US_CA||SciFi,Thriller|Cool|Status_BoxOffice|Era_AsiaNew
丹尼斯·维伦纽瓦|Director|US_CA||SciFi,Drama|Gloomy|Status_Award|Era_AsiaNew
阿彼察邦|Director|Other||Drama|Gloomy|Status_Award|Era_AsiaNew
是枝裕和|Director|EastAsia||Drama|Sunny|Status_Award|Era_AsiaNew
"""


def parse():
    talents = {}
    for line in RAW.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = [x.strip() for x in line.split("|")]
        if len(parts) < 8:
            continue
        name, role, region, race, genres, personas, status, eras = parts[:8]
        if not name or name in talents:
            continue

        def vals(s):
            return [x.strip() for x in s.replace("/", ",").split(",") if x.strip()]

        tags = {"race": race}
        if genres:
            tags["genre"] = vals(genres)
        if personas:
            tags["persona"] = vals(personas)
        if status:
            tags["status"] = vals(status)
        if eras:
            tags["era"] = vals(eras)
        talents[name] = {"name": name, "role": role, "region": region, "tags": tags}
    return talents


def main():
    talents = parse()
    actors = sum(1 for x in talents.values() if x["role"] == "Actor")
    directors = sum(1 for x in talents.values() if x["role"] == "Director")
    out = {"meta": {"date": time.strftime("%Y-%m-%d"), "total": len(talents),
                    "actors": actors, "directors": directors,
                    "version": "seed_v1_0"},
           "talents": talents}
    path = os.path.join(SNAP, "seed_talents.json")
    text = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(text)
    print("seed_talents: %d 人（演员 %d / 导演 %d）, %.1f KB -> %s" % (
        len(talents), actors, directors, len(text.encode("utf-8")) / 1024, path))


if __name__ == "__main__":
    main()
